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

# Line 1 and lines 5 to 8 are outside the cut; line 6 is the cut's end marker.
JIRA_ENDPOINT = "import x\nclass Fp {\n    int a\n}\n/*\n * REST Endpoint\n */\ndef live = 1\n"
# The cut keeps both imports, Cfp and DecisionRead; Analyzer and the endpoint are outside.
CONFLUENCE_ENDPOINT = ("import java.util.regex.Matcher\nimport java.util.regex.Pattern\nclass Cfp {\n}\n"
                       "class Analyzer {\n}\nclass DecisionRead {\n}\n/*\n * Endpoint\n */\n")
FILES = {
    ENDPOINT: JIRA_ENDPOINT,
    HARNESS: "def t = 1\ndef u = 2\n",
    "confluence/confluenceDCappFootprint.groovy": CONFLUENCE_ENDPOINT,
    "confluence/tests/confluenceDCappFootprint.tests.groovy": "def t = 1\n",
    "tools/parsecheck.groovy": "String p = 'a'\nprintln p\n",
    "tools/typechecked-config.groovy": "println 1\n",
}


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
    for name, text in FILES.items():
        path = tmp_path / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    return tmp_path


def test_units_name_every_unit_and_its_compiled_file_name(checkout):
    assert invoke("units").stdout.splitlines() == [
        "jira\tjiraDCappFootprint.groovy",
        "confluence\tconfluenceDCappFootprint.groovy",
        "parsecheck\tparsecheck.groovy",
        "typechecked-config\ttypechecked-config.groovy",
        "probe\tProbe.groovy",
    ]


def test_a_product_source_is_the_line_preserving_cut_followed_by_the_harness(checkout):
    result = invoke("source", "jira")
    assert result.returncode == 0, result.stderr
    assert result.stdout == "\nclass Fp {\n    int a\n}\n\n\n\n\ndef t = 1\ndef u = 2\n"


def test_a_tool_source_is_the_whole_file(checkout):
    assert invoke("source", "parsecheck").stdout == FILES["tools/parsecheck.groovy"]


def stock_key(line, column):
    # Groovy 3 StaticTypeCheckingVisitor.addError: (long) line << 16 + column.
    return (line << ((16 + column) % 64)) % 2**64


def test_the_probe_seeds_distinct_positions_whose_stock_keys_collide(checkout):
    lines = invoke("source", "probe").stdout.splitlines()
    seeded = {}
    for number, line in enumerate(lines, 1):
        if " = o.p" in line:
            seeded[(number, line.index("o.p") + 1)] = line.split(" = ")[1]
    assert seeded == {(3, 47): "o.p3", (5, 47): "o.p5", (8, 45): "o.p8", (16, 44): "o.p16"}
    assert lines[0] == "Object o = new Object()"
    # Stock Groovy keeps one error per key, so it reports only two of the four.
    assert len({stock_key(*position) for position in seeded}) == 2


def probe_log(*positions):
    return compiler_log(*(error_block(line, f"[Static type checking] - No such property: p{line}", column)
                          for line, column in positions))


def test_probe_check_passes_when_every_seeded_error_is_reported(checkout):
    result = invoke("probe-check", "--failed", stdin=probe_log((16, 44), (3, 47), (5, 47), (8, 45)))
    assert (result.returncode, result.stdout) == (0, "probe: all 4 seeded errors at colliding positions were reported\n")


@pytest.mark.parametrize("positions, failed", [(((3, 47), (8, 45)), True), ((), False)])
def test_probe_check_fails_when_the_checker_drops_an_error(checkout, positions, failed):
    result = invoke("probe-check", *(["--failed"] if failed else []), stdin=probe_log(*positions))
    assert result.returncode == 2
    assert "it drops errors, so the gate cannot be trusted" in result.stderr


def test_keys_map_errors_to_the_original_file_without_position(checkout):
    log = compiler_log(
        error_block(10, "[Static type checking] - No such   property: kind"),
        error_block(3, "[Static type checking] - Cannot find matching method Plugin#getKey().", 40),
        error_block(9, "[Static type checking] - No such   property: kind", 3),
    )
    result = invoke("keys", "jira", "--failed", stdin=log)
    assert result.returncode == 0, result.stderr
    assert result.stdout.splitlines() == [
        f"{ENDPOINT}\t[Static type checking] - Cannot find matching method Plugin#getKey().",
        f"{HARNESS}\t[Static type checking] - No such property: kind",
        f"{HARNESS}\t[Static type checking] - No such property: kind",
    ]


def test_keys_of_a_clean_compilation_are_empty(checkout):
    assert (invoke("keys", "jira").returncode, invoke("keys", "jira").stdout) == (0, "")


def test_keys_refuse_an_error_past_the_end_of_the_unit(checkout):
    result = invoke("keys", "jira", "--failed", stdin=compiler_log(error_block(11, "a")))
    assert result.returncode == 2
    assert "error at line 11 is past the end of the unit" in result.stderr


@pytest.mark.parametrize("log, failed, reason", [
    ("Exception in thread \"main\" java.lang.OutOfMemoryError\n", True, "without an error report"),
    (compiler_log(error_block(1, "a")).replace("1 error", "2 errors"), True, "reported 2 errors, 1 were read"),
    (" @ line 1, column 2.\n1 error\n", True, "reported 1 errors, 0 were read"),
    ("x\n @ line 1, column 2.\n1 error\n", True, "reported 1 errors, 0 were read"),
    (compiler_log(error_block(1, "a")), False, "from a compilation that succeeded"),
])
def test_keys_fail_closed_on_a_log_they_cannot_account_for(checkout, log, failed, reason):
    result = invoke("keys", "jira", *(["--failed"] if failed else []), stdin=log)
    assert result.returncode == 2
    assert reason in result.stderr


@pytest.mark.parametrize("line", [" @ line 1, row 2.", " @ line x, column 2.", " @ line 1 column 2 now."])
def test_keys_ignore_lines_that_only_resemble_a_position(checkout, line):
    result = invoke("keys", "jira", "--failed", stdin=f"h: 1: m\n{line}\n0 errors\n")
    assert (result.returncode, result.stdout) == (0, "")


def test_keys_report_a_missing_endpoint(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    result = invoke("keys", "jira")
    assert result.returncode == 2
    assert "jiraDCappFootprint.groovy" in result.stderr


def test_keys_report_an_endpoint_the_cut_cannot_find_its_markers_in(checkout):
    (checkout / ENDPOINT).write_text("class Fp {\n}\n", encoding="utf-8")
    result = invoke("keys", "jira")
    assert result.returncode == 2
    assert "jira: expected exactly one source marker" in result.stderr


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


def diff(path, *hunks, old=None):
    old = f"a/{path}" if old is None else old
    new = "/dev/null" if path is None else f"b/{path}"
    return f"diff --git x y\n--- {old}\n+++ {new}\n" + "".join(f"{hunk}\n+x\n" for hunk in hunks)


def test_scope_passes_changes_inside_the_units_and_on_blank_lines(checkout):
    changes = (diff(ENDPOINT, "@@ -2,2 +2,3 @@")            # the cut: Fp
               + diff(ENDPOINT, "@@ -3 +3 @@ void f()")      # a count of one is implicit
               + diff(HARNESS, "@@ -0,0 +1,2 @@")
               + diff("confluence/confluenceDCappFootprint.groovy", "@@ -1,0 +1 @@", "@@ -8 +7,2 @@")
               + diff("tools/typechecked-config.groovy", "@@ -0,0 +1 @@", old="/dev/null")
               + diff("README.md", "@@ -1 +1,40 @@")          # not Groovy
               + diff(None, "@@ -1,9 +0,0 @@", old="a/old.groovy"))  # a deleted file
    # Line 12 of the Confluence endpoint is blank: the file ends with a newline only.
    (checkout / "confluence/confluenceDCappFootprint.groovy").write_text(CONFLUENCE_ENDPOINT + "\n", encoding="utf-8")
    result = invoke("scope", stdin=changes + diff("confluence/confluenceDCappFootprint.groovy", "@@ -11,0 +12 @@"))
    assert (result.returncode, result.stdout) == (0, "Groovy scope: 10 changed line(s), 0 outside the type-checked units\n")


def test_scope_fails_on_changes_outside_the_units(checkout):
    changes = (diff(ENDPOINT, "@@ -1 +1 @@", "@@ -6,0 +7,2 @@")        # import and the live endpoint
               + diff(ENDPOINT, "@@ -3,1 +2,0 @@")                     # a deletion touches lines 2 and 3
               + diff("confluence/confluenceDCappFootprint.groovy", "@@ -5,2 +5,2 @@")  # Analyzer
               + diff("confluence/tools/scriptRunnerRegistryProbe.groovy", "@@ -0,0 +1,3 @@", old="/dev/null"))
    result = invoke("scope", stdin=changes)
    assert result.returncode == 1
    message = "::Groovy change outside the static type check scope; it cannot be type-checked in CI (see CONTRIBUTING.md)"
    assert result.stdout.splitlines() == [
        f"::error file=confluence/confluenceDCappFootprint.groovy,line=5,endLine=6{message}",
        f"::error file=confluence/tools/scriptRunnerRegistryProbe.groovy,line=1,endLine=3{message}",
        f"::error file={ENDPOINT},line=1,endLine=1{message}",
        f"::error file={ENDPOINT},line=7,endLine=8{message}",
        "Groovy scope: 10 changed line(s), 8 outside the type-checked units",
    ]


def test_scope_treats_a_deletion_at_the_top_as_touching_line_one(checkout):
    result = invoke("scope", stdin=diff(ENDPOINT, "@@ -1 +0,0 @@"))
    assert result.returncode == 1
    assert result.stdout.splitlines()[-1] == "Groovy scope: 1 changed line(s), 1 outside the type-checked units"
