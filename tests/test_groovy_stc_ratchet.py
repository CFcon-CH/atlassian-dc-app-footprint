from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
import runpy
from types import SimpleNamespace
from unittest.mock import patch

import pytest


TOOL = Path(__file__).resolve().parents[1] / "tools" / "groovy-stc-ratchet.py"
ENDPOINT = "jira/jiraDCappFootprint.groovy"
HARNESS = "jira/tests/jiraDCappFootprint.tests.groovy"
TOOLCHAIN = "# groovy=3.0.21\n# java=17\n"


def invoke(*args):
    out, err = StringIO(), StringIO()
    with patch("sys.argv", [str(TOOL), *args]), redirect_stdout(out), redirect_stderr(err):
        with pytest.raises(SystemExit) as exit_info:
            runpy.run_path(str(TOOL), run_name="__main__")
    return SimpleNamespace(returncode=exit_info.value.code, stdout=out.getvalue(), stderr=err.getvalue())


def test_importing_the_tool_runs_nothing():
    with patch("sys.argv", [str(TOOL), "check"]):
        assert callable(runpy.run_path(str(TOOL))["main"])


def error_block(line, message, column=9):
    # The exact shape FileSystemCompiler prints for one error.
    return (f"/tmp/work/jira/jiraDCappFootprint.groovy: {line}: {message}\n"
            f" @ line {line}, column {column}.\n"
            f"       it.module + \" \" + it.code: 7: + it.kind }} }},\n"
            f"           ^\n\n")


def compiler_log(*blocks):
    count = len(blocks)
    return ("org.codehaus.groovy.control.MultipleCompilationErrorsException: startup failed:\n"
            + "".join(blocks) + f"{count} error{'s' if count != 1 else ''}\n\n")


@pytest.fixture
def checkout(tmp_path, monkeypatch):
    # A three-line endpoint, so line 4 and later of the cut belong to the harness.
    endpoint = tmp_path / ENDPOINT
    endpoint.parent.mkdir(parents=True)
    endpoint.write_text("class Fp {\n}\n// REST Endpoint\n", encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    return tmp_path


def write(path, text):
    path.write_text(text, encoding="utf-8")
    return str(path)


def test_extract_keys_errors_by_original_file_without_coordinates(checkout):
    log = compiler_log(
        error_block(10, "[Static type checking] - No such property: kind for class: java.lang.Object"),
        error_block(3, "[Static type checking] - Cannot find matching   method Plugin#getKey()."),
        error_block(12, "[Static type checking] - No such property: kind for class: java.lang.Object", 40),
    )
    result = invoke("extract", "jira", write(checkout / "stc.log", log), "--failed")
    assert result.returncode == 0, result.stderr
    assert result.stdout.splitlines() == [
        f"{ENDPOINT}\t[Static type checking] - Cannot find matching method Plugin#getKey().",
        f"{HARNESS}\t[Static type checking] - No such property: kind for class: java.lang.Object",
        f"{HARNESS}\t[Static type checking] - No such property: kind for class: java.lang.Object",
    ]


def test_extract_merges_the_shifted_pass_by_position(checkout):
    # Groovy drops an error whose position key collides with a reported one. The
    # second pass is one line lower: the same error there is line + 1, and an error
    # the first pass dropped shows up.
    first = compiler_log(error_block(10, "A"), error_block(12, "A", 40))
    second = compiler_log(error_block(11, "A"), error_block(13, "A", 40), error_block(6, "C", 3))
    result = invoke("extract", "jira", write(checkout / "shift0.log", first),
                    write(checkout / "shift1.log", second), "--failed")
    assert result.returncode == 0, result.stderr
    assert result.stdout.splitlines() == [f"{HARNESS}\tA", f"{HARNESS}\tA", f"{HARNESS}\tC"]


def test_extract_of_a_clean_compilation_is_empty(checkout):
    log = write(checkout / "stc.log", "")
    result = invoke("extract", "jira", log, log)
    assert (result.returncode, result.stdout) == (0, "")


@pytest.mark.parametrize("log, failed, reason", [
    ("Exception in thread \"main\" java.lang.OutOfMemoryError\n", True, "without an error report"),
    (compiler_log(error_block(1, "a")).replace("1 error", "2 errors"), True, "reported 2 errors, 1 were read"),
    (compiler_log(error_block(1, "a")), False, "from a compilation that succeeded"),
])
def test_extract_fails_closed_on_a_log_it_cannot_account_for(checkout, log, failed, reason):
    args = ["extract", "jira", write(checkout / "stc.log", log)] + (["--failed"] if failed else [])
    result = invoke(*args)
    assert result.returncode == 2
    assert reason in result.stderr


def test_extract_reports_a_missing_endpoint(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    result = invoke("extract", "jira", write(tmp_path / "stc.log", ""))
    assert result.returncode == 2
    assert "jiraDCappFootprint.groovy" in result.stderr


def keys_file(tmp_path, name, *keys, toolchain=TOOLCHAIN, header="# comment\n"):
    return write(tmp_path / name, header + toolchain + "".join(f"{ENDPOINT}\t{key}\n" for key in keys))


def test_check_passes_when_nothing_is_new_and_reports_fixed_errors(tmp_path):
    baseline = keys_file(tmp_path, "baseline", "A", "A", "B")
    current = keys_file(tmp_path, "current", "A", "B")
    result = invoke("check", baseline, current)
    assert result.returncode == 0
    assert result.stdout.splitlines() == [
        f"::notice file={ENDPOINT}::Fixed static type check error (x1), "
        "run 'shrink' to drop it from the baseline: A",
        "STC errors: 2 now, 3 in the baseline, 0 new, 1 fixed",
    ]


def test_check_compares_sets_so_a_fix_cannot_hide_a_new_error(tmp_path):
    baseline = keys_file(tmp_path, "baseline", "A", "B")
    current = keys_file(tmp_path, "current", "A", "C")
    result = invoke("check", baseline, current)
    assert result.returncode == 1
    assert f"::error file={ENDPOINT}::New static type check error (x1): C" in result.stdout
    assert "STC errors: 2 now, 2 in the baseline, 1 new, 1 fixed" in result.stdout


def test_check_fails_when_a_known_message_occurs_more_often(tmp_path):
    baseline = keys_file(tmp_path, "baseline", "A")
    current = keys_file(tmp_path, "current", "A", "A", "A")
    result = invoke("check", baseline, current)
    assert result.returncode == 1
    assert f"::error file={ENDPOINT}::New static type check error (x2): A" in result.stdout


@pytest.mark.parametrize("toolchain, name", [("# groovy=4.0.0\n# java=17\n", "groovy"),
                                             ("# groovy=3.0.21\n", "java")])
def test_check_refuses_a_baseline_from_another_toolchain(tmp_path, toolchain, name):
    baseline = keys_file(tmp_path, "baseline", "A")
    current = keys_file(tmp_path, "current", "A", toolchain=toolchain)
    result = invoke("check", baseline, current)
    assert result.returncode == 2
    assert f"{name} " in result.stderr and "only valid for its toolchain" in result.stderr


def test_shrink_drops_fixed_errors_and_never_adds_new_ones(tmp_path):
    baseline = keys_file(tmp_path, "baseline", "B", "A", "A", header="# keep me\n")
    current = keys_file(tmp_path, "current", "A", "C")
    result = invoke("shrink", baseline, current)
    assert result.returncode == 0
    assert result.stdout == f"dropped 2 fixed error(s) from {baseline}\n"
    assert Path(baseline).read_text(encoding="utf-8") == f"# keep me\n{TOOLCHAIN}{ENDPOINT}\tA\n"
    assert invoke("check", baseline, current).returncode == 1


def test_check_reports_an_unreadable_file(tmp_path):
    result = invoke("check", str(tmp_path / "missing"), str(tmp_path / "missing"))
    assert result.returncode == 2
    assert "missing" in result.stderr
