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
BASELINE = "tools/groovy-stc-baseline.txt"
TOOLCHAIN = "# groovy=3.0.21\n# java=17\n"


def invoke(*args, stdin=""):
    out, err = StringIO(), StringIO()
    with (patch("sys.argv", [str(TOOL), *args]), patch("sys.stdin", StringIO(stdin)),
          redirect_stdout(out), redirect_stderr(err)):
        with pytest.raises(SystemExit) as exit_info:
            runpy.run_path(str(TOOL), run_name="__main__")
    return SimpleNamespace(returncode=exit_info.value.code, stdout=out.getvalue(), stderr=err.getvalue())


def test_importing_the_tool_runs_nothing():
    with patch("sys.argv", [str(TOOL), "check"]):
        assert callable(runpy.run_path(str(TOOL))["main"])


def error_block(line, message, column=9):
    # The exact shape FileSystemCompiler prints for one error, including a source
    # excerpt that itself looks like a header.
    return (f"/tmp/work/jira/jiraDCappFootprint.groovy: {line}: {message}\n"
            f" @ line {line}, column {column}.\n"
            f"   x: {line}: y\n"
            f"     ^\n\n")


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
    (tmp_path / "tools").mkdir()
    monkeypatch.chdir(tmp_path)
    return tmp_path


def test_extract_reads_positioned_errors_and_undoes_the_shift(checkout):
    log = compiler_log(
        error_block(11, "[Static type checking] - No such   property: kind"),
        error_block(4, "[Static type checking] - Cannot find matching method Plugin#getKey().", 40),
    )
    result = invoke("extract", "jira", "1", "--failed", stdin=log)
    assert result.returncode == 0, result.stderr
    assert result.stdout.splitlines() == [
        "3\t40\t[Static type checking] - Cannot find matching method Plugin#getKey().",
        "10\t9\t[Static type checking] - No such property: kind",
    ]


def test_extract_of_a_clean_compilation_is_empty(checkout):
    assert (invoke("extract", "jira", "0").returncode, invoke("extract", "jira", "0").stdout) == (0, "")


@pytest.mark.parametrize("log, failed, reason", [
    ("Exception in thread \"main\" java.lang.OutOfMemoryError\n", True, "without an error report"),
    (compiler_log(error_block(1, "a")).replace("1 error", "2 errors"), True, "reported 2 errors, 1 were read"),
    (" @ line 1, column 2.\n1 error\n", True, "reported 1 errors, 0 were read"),
    ("x\n @ line 1, column 2.\n1 error\n", True, "reported 1 errors, 0 were read"),
    (compiler_log(error_block(1, "a")), False, "from a compilation that succeeded"),
])
def test_extract_fails_closed_on_a_log_it_cannot_account_for(checkout, log, failed, reason):
    result = invoke("extract", "jira", "0", *(["--failed"] if failed else []), stdin=log)
    assert result.returncode == 2
    assert reason in result.stderr


@pytest.mark.parametrize("line", [" @ line 1, row 2.", " @ line x, column 2.", " @ line 1 column 2 now."])
def test_extract_ignores_lines_that_only_resemble_a_position(checkout, line):
    result = invoke("extract", "jira", "0", "--failed", stdin=f"h: 1: m\n{line}\n0 errors\n")
    assert (result.returncode, result.stdout) == (0, "")


def test_keys_merge_both_passes_by_position_and_map_to_the_original_file(checkout):
    # Groovy drops an error whose position key collides with a reported one. The
    # shifted pass finds it; an error both passes report counts once.
    records = "10\t9\tA\n12\t40\tA\n2\t5\tB\n10\t9\tA\n5\t3\tC\n"
    result = invoke("keys", "jira", stdin=records)
    assert result.returncode == 0, result.stderr
    assert result.stdout.splitlines() == [f"{ENDPOINT}\tB", f"{HARNESS}\tA", f"{HARNESS}\tA", f"{HARNESS}\tC"]


def test_keys_report_a_missing_endpoint(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    result = invoke("keys", "jira")
    assert result.returncode == 2
    assert "jiraDCappFootprint.groovy" in result.stderr


def key_list(*keys, toolchain=TOOLCHAIN, header="# comment\n"):
    return header + toolchain + "".join(f"{ENDPOINT}\t{key}\n" for key in keys)


def baseline(checkout, *keys, header="# comment\n"):
    path = checkout / BASELINE
    path.write_text(key_list(*keys, header=header), encoding="utf-8")
    return path


def test_check_passes_when_nothing_is_new_and_reports_fixed_errors(checkout):
    baseline(checkout, "A", "A", "B")
    result = invoke("check", stdin=key_list("A", "B"))
    assert result.returncode == 0
    assert result.stdout.splitlines() == [
        f"::notice file={ENDPOINT}::Fixed static type check error (x1), "
        "run 'shrink' to drop it from the baseline: A",
        "STC errors: 2 now, 3 in the baseline, 0 new, 1 fixed",
    ]


def test_check_compares_sets_so_a_fix_cannot_hide_a_new_error(checkout):
    baseline(checkout, "A", "B")
    result = invoke("check", stdin=key_list("A", "C"))
    assert result.returncode == 1
    assert f"::error file={ENDPOINT}::New static type check error (x1): C" in result.stdout
    assert "STC errors: 2 now, 2 in the baseline, 1 new, 1 fixed" in result.stdout


def test_check_fails_when_a_known_message_occurs_more_often(checkout):
    baseline(checkout, "A")
    result = invoke("check", stdin=key_list("A", "A", "A"))
    assert result.returncode == 1
    assert f"::error file={ENDPOINT}::New static type check error (x2): A" in result.stdout


@pytest.mark.parametrize("toolchain, name", [("# groovy=4.0.0\n# java=17\n", "groovy"),
                                             ("# groovy=3.0.21\n", "java")])
def test_check_refuses_a_baseline_from_another_toolchain(checkout, toolchain, name):
    baseline(checkout, "A")
    result = invoke("check", stdin=key_list("A", toolchain=toolchain))
    assert result.returncode == 2
    assert f"{name} " in result.stderr and "only valid for its toolchain" in result.stderr


def test_shrink_drops_fixed_errors_and_never_adds_new_ones(checkout):
    path = baseline(checkout, "B", "A", "A", header="# keep me\n")
    current = key_list("A", "C")
    result = invoke("shrink", stdin=current)
    assert result.returncode == 0
    assert result.stdout == f"dropped 2 fixed error(s) from {BASELINE}\n"
    assert path.read_text(encoding="utf-8") == f"# keep me\n{TOOLCHAIN}{ENDPOINT}\tA\n"
    assert invoke("check", stdin=current).returncode == 1


def test_check_reports_a_missing_baseline(checkout):
    result = invoke("check", stdin=key_list("A"))
    assert result.returncode == 2
    assert "groovy-stc-baseline.txt" in result.stderr
