from contextlib import redirect_stderr, redirect_stdout
from io import BytesIO, StringIO, TextIOWrapper
import os
from pathlib import Path
import runpy
import shlex
import subprocess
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
    "tools/executable-lines.groovy": "println 1\n",
    "tools/parsecheck.groovy": "String p = 'a'\nprintln p\n",
    "tools/typechecked-config.groovy": "println 1\n",
}


def invoke(*args, stdin=""):
    out, err = StringIO(), StringIO()
    data = stdin if isinstance(stdin, bytes) else stdin.encode("utf-8")
    with (patch("sys.argv", [str(TOOL), *args]), patch("sys.stdin", TextIOWrapper(BytesIO(data), encoding="utf-8")),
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
def checkout(tmp_path, monkeypatch, write_plan):
    write_plan()
    for name, text in FILES.items():
        path = tmp_path / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8", newline='\n')
    monkeypatch.chdir(tmp_path)
    return tmp_path


def test_units_name_every_unit_and_its_compiled_file_name(checkout):
    assert invoke("units").stdout.splitlines() == [
        "jira\tjiraDCappFootprint.groovy",
        "confluence\tconfluenceDCappFootprint.groovy",
        "executable-lines\texecutable-lines.groovy",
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


def test_diagnostics_in_shared_sources_cannot_inherit_a_product_allowance(checkout, write_plan):
    path = 'shared/Shared.groovy'
    write(path, 'class Shared {\n    int feature\n}\n')
    before, after = JIRA_ENDPOINT.split('/*\n', 1)
    write(ENDPOINT, before)
    write('jira/Tail.groovy', '/*\n' + after)
    write_plan(**{'jiraDCappFootprint.groovy': [ENDPOINT, path, 'jira/Tail.groovy']})
    result = invoke('keys', 'jira', '--failed', stdin=compiler_log(error_block(6, 'known message')))
    assert result.stdout == f'{path}\tknown message\n'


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


def test_keys_report_a_missing_endpoint(tmp_path, monkeypatch, write_plan):
    write_plan()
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


WORKFLOW = TOOL.parents[1] / ".github" / "workflows" / "ci.yml"
PROBE_FILE = "confluence/tools/scriptRunnerRegistryProbe.groovy"
CONFLUENCE = "confluence/confluenceDCappFootprint.groovy"
OUTSIDE = "outside the static type check scope; it cannot be type-checked in CI (see CONTRIBUTING.md)"
# Git as on a fresh CI runner: no global or system configuration, no inherited repository.
GIT_ENV = {**{name: value for name, value in os.environ.items() if not name.startswith("GIT_")},
           "GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1",
           "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@example.com",
           "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@example.com"}


def ci_diff_command():
    """Return the scope step's own 'git diff' command, so the tests feed the tool what CI does."""
    commands = [line.strip() for line in WORKFLOW.read_text(encoding="utf-8").splitlines()
                if line.strip().startswith("git diff ")]
    assert len(commands) == 1
    return shlex.split(commands[0].split(" > ")[0])


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, env=GIT_ENV).stdout


def write(name, content):
    path = Path(name)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content if isinstance(content, bytes) else content.encode("utf-8"))


def commit():
    git("add", "-A")
    git("commit", "-q", "--allow-empty", "-m", "commit")


def ci_scope(*options):
    """Commit the work tree and run scope on the CI diff of that commit, options added to it."""
    commit()
    command = ci_diff_command()
    result = invoke("scope", stdin=git(command[1], *options, *command[2:]))
    return SimpleNamespace(returncode=result.returncode, lines=result.stdout.splitlines(), stderr=result.stderr)


def change(path, first, last=None):
    return f"::error file={path},line={first},endLine={first if last is None else last}::Groovy change {OUTSIDE}"


def deletion(path, location):
    return f"::error file={path}::Groovy deletion ({location}) {OUTSIDE}"


def summary(changes, outside, files):
    return (f"Groovy scope: {changes} changed line(s) or deletion(s), {outside} outside the type-checked units; "
            f"{files} file(s) deleted, moved or binary outside them")


@pytest.fixture
def repo(checkout):
    # As bytes, so the edits below change exactly the lines they mean to on every OS.
    for name, text in {**FILES, PROBE_FILE: "def probe = 1\ndef more = 2\n"}.items():
        write(name, text)
    git("init", "-q")
    commit()
    return checkout


def test_the_tests_feed_the_scope_step_its_own_diff_command():
    assert ci_diff_command() == ["git", "diff", "-U0", "--no-color", "--no-ext-diff", "HEAD^1", "HEAD",
                                 "--", "*.groovy"]


def test_scope_passes_changes_inside_the_units_and_on_blank_lines(repo):
    write(ENDPOINT, JIRA_ENDPOINT.replace("    int a\n", "    long a\n    int b\n"))   # the cut: Fp
    write(HARNESS, FILES[HARNESS] + "def v = 3\n")
    write(CONFLUENCE, CONFLUENCE_ENDPOINT + "\n")                                     # a blank line
    write("tools/typechecked-config.groovy", "println 1\nprintln 2\n")
    write("README.md", "not Groovy\n")
    result = ci_scope()
    assert (result.returncode, result.lines) == (0, [summary(6, 0, 0)])


def test_scope_reports_changes_outside_the_units(repo):
    endpoint = JIRA_ENDPOINT.replace("import x\n", "import y\n").replace("    int a\n", "")
    write(ENDPOINT, endpoint + "def more = 2\ndef most = 3\n")    # import, a deletion in the cut, the live endpoint
    write(CONFLUENCE, CONFLUENCE_ENDPOINT.replace("class Analyzer {\n", "class Analyzer {\n    int n\n"))
    write(PROBE_FILE, "def probe = 1\ndef more = 2\ndef third = 3\n")
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [
        change(CONFLUENCE, 6),
        change(PROBE_FILE, 3),
        change(ENDPOINT, 1),
        change(ENDPOINT, 8, 9),
        deletion(ENDPOINT, "old line 1"),
        summary(7, 6, 0),
    ]


def test_scope_reports_new_paths_git_quotes_or_ends_with_a_tab(repo):
    for name in ("scope with spaces.groovy", "scope \u00fc.groovy", "jira/a,b.groovy"):
        write(name, "def x = 1\n")
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [
        change("jira/a%2Cb.groovy", 1),
        change("scope with spaces.groovy", 1),
        change("scope \u00fc.groovy", 1),
        summary(3, 3, 0),
    ]


def test_scope_reports_deleted_files(repo):
    write("jira/empty.groovy", "")
    commit()
    for name in (PROBE_FILE, "jira/empty.groovy"):
        Path(name).unlink()
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [
        f"::error file={PROBE_FILE}::Groovy file deleted {OUTSIDE}",
        f"::error file=jira/empty.groovy::Groovy file deleted {OUTSIDE}",
        summary(0, 0, 2),
    ]


def test_scope_reports_files_renamed_outside_the_units(repo):
    write("jira/old.groovy", "def a = 1\ndef b = 2\ndef c = 3\ndef d = 4\n")
    commit()
    Path(PROBE_FILE).rename("confluence/tools/registry probe.groovy")             # a pure rename
    Path("jira/old.groovy").unlink()
    write("jira/new.groovy", "def a = 1\ndef b = 2\ndef c = 3\ndef d = 4\ndef e = 5\n")
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [
        f"::error file=confluence/tools/registry probe.groovy::Groovy file renamed from {PROBE_FILE} {OUTSIDE}",
        f"::error file=jira/new.groovy::Groovy file renamed from jira/old.groovy {OUTSIDE}",
        change("jira/new.groovy", 5),
        summary(1, 1, 2),
    ]


def test_scope_passes_a_file_renamed_into_a_unit(repo):
    Path(HARNESS).rename("jira/tests/draft.groovy")
    commit()
    Path("jira/tests/draft.groovy").rename(HARNESS)
    result = ci_scope()
    assert (result.returncode, result.lines) == (0, [summary(0, 0, 0)])


def test_scope_reports_a_copy_where_git_detects_copies(repo):
    write("confluence/tools/copy.groovy", "def probe = 1\ndef more = 2\n")
    result = ci_scope("-C", "--find-copies-harder")
    assert result.returncode == 1
    assert result.lines == [f"::error file=confluence/tools/copy.groovy::Groovy file copied from {PROBE_FILE} "
                            f"{OUTSIDE}", summary(0, 0, 1)]


def test_scope_reports_a_binary_change(repo):
    write("jira/blob.groovy", b"def x = 1\0\n")
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [f"::error file=jira/blob.groovy::Groovy file changed as binary {OUTSIDE}",
                            summary(0, 0, 1)]


def test_scope_reads_hunk_bodies_by_their_counts(repo):
    write(PROBE_FILE, "def probe = 1\n-- gone\nlast")
    commit()
    # Changed lines that read like file headers, a line with a carriage return and a
    # form feed inside, and no newline at the end on either side.
    write(PROBE_FILE, "def probe = 1\n++ b/README.md\nx\ry\fz\nlast line")
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [change(PROBE_FILE, 2, 4), deletion(PROBE_FILE, "old lines 2–3"), summary(5, 5, 0)]


def test_scope_reports_a_deletion_outside_the_units_between_blank_lines(repo):
    write(ENDPOINT, JIRA_ENDPOINT + "\ndef gone = 2\n\ndef kept = 3\n")
    commit()
    write(ENDPOINT, JIRA_ENDPOINT + "\n\ndef kept = 3\n")
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [deletion(ENDPOINT, "old line 10"), summary(1, 1, 0)]


@pytest.mark.parametrize("replacement", ["", "    int checked\n"], ids=["pure deletion", "mixed hunk"])
def test_scope_reports_removal_of_an_unchecked_gap_between_checked_lines(repo, replacement):
    # The comment and declaration are not in the cut, but both neighbors are.
    gap = "// ScriptRunner wiring\n@BaseScript CustomEndpointDelegate delegate\n"
    write(CONFLUENCE, CONFLUENCE_ENDPOINT.replace("class Cfp {\n", gap + "class Cfp {\n"))
    commit()
    # In the mixed case Git includes the changed checked class declaration in
    # the same hunk. Every added line is in the cut, but not every removal is.
    current = CONFLUENCE_ENDPOINT
    if replacement:
        current = current.replace("class Cfp {\n}", "class Cfp { // checked\n" + replacement + "}")
    write(CONFLUENCE, current)
    result = ci_scope()
    assert result.returncode == 1, result.lines
    assert result.lines == [deletion(CONFLUENCE, "old lines 3–4"), summary(5 if replacement else 2, 2, 0)]


def test_scope_reports_a_deletion_in_a_file_of_no_unit(repo):
    write(PROBE_FILE, "def probe = 1\n")
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [deletion(PROBE_FILE, "old line 2"), summary(1, 1, 0)]


def test_scope_reports_shared_line_when_any_consumer_is_unchecked(repo, write_plan):
    path = 'shared/Shared.groovy'
    write(path, '\n// common\nclass Shared {\n    int count\n}\n')
    jira, tail = JIRA_ENDPOINT.split('/*\n', 1)
    write(ENDPOINT, jira)
    write('jira/Tail.groovy', '/*\n' + tail)
    write_plan(**{'jiraDCappFootprint.groovy': [ENDPOINT, path, 'jira/Tail.groovy'],
                  'confluenceDCappFootprint.groovy': [path, CONFLUENCE]})
    commit()
    write(path, '\n// comment\nclass Shared {\n    int count\n    int second\n}\n')
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [change(path, 2), change(path, 5), deletion(path, 'old line 2'), summary(3, 3, 0)]


@pytest.mark.parametrize(('product', 'path', 'head', 'tail', 'outside'), [
    ('jira', ENDPOINT, 'import x\nclass Fp {\n    int a\n}\n',
     '/*\n * REST Endpoint\n */\ndef live = 1\n', 'old line 1'),
    ('confluence', CONFLUENCE, CONFLUENCE_ENDPOINT.split('class DecisionRead')[0],
     'class DecisionRead {\n}\n/*\n * Endpoint\n */\n', 'old lines 5–6'),
])
def test_scope_uses_legacy_preimage_when_endpoint_path_becomes_a_tail(
        repo, write_plan, product, path, head, tail, outside):
    assert Path(path).read_text(encoding='utf-8') == head + tail
    prefix = f'{product}/src/Prefix.groovy'
    write(prefix, head)
    write(path, tail)
    write_plan(**{Path(path).name: [prefix, path]})
    result = ci_scope()
    assert result.returncode == 1, result.stderr
    assert deletion(path, outside) in result.lines
    assert result.lines[-1].startswith('Groovy scope:')


def test_scope_passes_a_deletion_inside_the_units(repo):
    write(ENDPOINT, JIRA_ENDPOINT.replace("    int a\n", "    int a\n\n    int b\n\n"))
    commit()
    write(ENDPOINT, JIRA_ENDPOINT.replace("    int a\n", "    int a\n\n\n"))       # Fp loses b
    result = ci_scope()
    assert (result.returncode, result.lines) == (0, [summary(1, 0, 0)])


def test_scope_reports_a_deletion_at_the_top_next_to_the_unit(repo):
    write(ENDPOINT, JIRA_ENDPOINT.replace("import x\n", ""))                          # line 1 is now Fp
    result = ci_scope()
    assert result.returncode == 1
    assert result.lines == [deletion(ENDPOINT, "old line 1"), summary(1, 1, 0)]


def test_scope_reads_named_c_escapes_and_ignores_other_files(checkout):
    # What Git on Linux writes for a path with a double quote and a backslash.
    diff = ('diff --git a/README.md b/README.md\n--- a/README.md\n+++ b/README.md\n@@ -1 +1 @@\n-a\n+b\n'
            'diff --git "a/q\\"t\\\\u.groovy" "b/q\\"t\\\\u.groovy"\nnew file mode 100644\n'
            'index 0000000..e69de29\n--- /dev/null\n+++ "b/q\\"t\\\\u.groovy"\n@@ -0,0 +1 @@\n+x\n')
    result = invoke("scope", stdin=diff)
    assert result.returncode == 1
    assert result.stdout.splitlines() == [change('q"t\\u.groovy', 1), summary(1, 1, 0)]


def test_scope_reports_a_change_past_the_end_of_a_unit_file(checkout):
    diff = f"diff --git a/{HARNESS} b/{HARNESS}\n--- a/{HARNESS}\n+++ b/{HARNESS}\n@@ -2,0 +3 @@\n+x\n"
    result = invoke("scope", stdin=diff)
    assert result.stdout.splitlines() == [change(HARNESS, 3), summary(1, 1, 0)]


GROOVY = "diff --git a/x.groovy b/x.groovy\n"
HEADERS = GROOVY + "--- a/x.groovy\n+++ b/x.groovy\n"


@pytest.mark.parametrize("diff, reason", [
    ("index 1..2\n", "expected 'diff --git', got 'index 1..2'"),
    (GROOVY + '--- "a/x\n', "unterminated quoted path"),
    (GROOVY + '--- "\n', "unterminated quoted path"),
    (GROOVY + '--- "a/\\q"\n', "unknown escape in the quoted path"),
    (GROOVY + "--- c/x.groovy\n", "expected a path starting with a/"),
    (GROOVY + "similarity 1%\n", "unexpected line 'similarity 1%'"),
    (GROOVY + "@@ -1 +1\n", "unexpected line '@@ -1 +1'"),
    (HEADERS + "@@ -1 +1 @@\n+y\n", "a hunk ends early at '+y'"),
    (HEADERS + "@@ -1 +1 @@\n-y\n", "the last hunk is incomplete"),
    (HEADERS + "@@ -1 +1 @@\n-y\n+z\nindex 1..2\n", "unexpected line 'index 1..2'"),
    ("diff --git a/x.groovy b/yy.groovy\nindex abcd..abcd\n", "a file change names no path"),
])
def test_scope_aborts_on_a_diff_it_cannot_fully_read(checkout, diff, reason):
    result = invoke("scope", stdin=diff)
    assert (result.returncode, result.stdout) == (2, "")
    assert f"diff: {reason}" in result.stderr


def test_scope_of_an_empty_diff_passes(checkout):
    assert (invoke("scope").returncode, invoke("scope").stdout) == (0, summary(0, 0, 0) + "\n")


def test_scope_reads_a_changed_line_that_is_not_utf8(checkout):
    diff = f"diff --git a/{PROBE_FILE} b/{PROBE_FILE}\n--- a/{PROBE_FILE}\n+++ b/{PROBE_FILE}\n@@ -1 +1 @@\n"
    result = invoke("scope", stdin=diff.encode("utf-8") + b"-x\n+\xe9\n")
    assert result.stdout.splitlines() == [change(PROBE_FILE, 1), deletion(PROBE_FILE, "old line 1"), summary(2, 2, 0)]


@pytest.mark.parametrize("header, start, reason", [
    (b"", 1, "missing old blob ID"),
    (b"index deadbeefdeadbeefdeadbeefdeadbeefdeadbeef..abcd\n", 1, "cannot read old blob"),
    (b"index not-a-blob..abcd\n", 1, "unexpected line"),
    (None, 0, "removed lines out of range"),
    (None, 99, "removed lines out of range"),
])
def test_scope_aborts_if_old_scope_cannot_be_read(repo, header, start, reason):
    if header is None:
        header = b"index " + git("rev-parse", f"HEAD:{ENDPOINT}").strip() + b"..abcd\n"
    diff = (f"diff --git a/{ENDPOINT} b/{ENDPOINT}\n".encode() + header
            + f"--- a/{ENDPOINT}\n+++ b/{ENDPOINT}\n@@ -{start} +0,0 @@\n-import x\n".encode())
    result = invoke("scope", stdin=diff)
    assert (result.returncode, result.stdout) == (2, "")
    assert reason in result.stderr


def test_scope_aborts_if_only_the_old_cut_is_invalid(repo):
    write(ENDPOINT, JIRA_ENDPOINT.replace("class Fp {", "class F {"))
    commit()
    write(ENDPOINT, JIRA_ENDPOINT)
    result = ci_scope()
    assert (result.returncode, result.lines) == (2, [])
    assert "jira: expected exactly one source marker" in result.stderr
