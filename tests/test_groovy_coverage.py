from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
from textwrap import dedent
from types import SimpleNamespace
from unittest.mock import patch
from xml.etree import ElementTree as ET

import pytest


TOOL = Path(__file__).resolve().parents[1] / "tools" / "groovy-coverage.py"
JIRA_SOURCE = "// header\nclass Fp {}\nreturn 1\n/*\n * REST Endpoint\n */\n"


@pytest.fixture(autouse=True)
def plan(write_plan):
    write_plan()


def write_checkout(tmp_path, product, text):
    endpoint = tmp_path / product / f"{product}DCappFootprint.groovy"
    harness = endpoint.parent / "tests" / f"{product}DCappFootprint.tests.groovy"
    harness.parent.mkdir(parents=True, exist_ok=True)
    endpoint.write_text(text, encoding="utf-8", newline='\n')
    harness.write_text("assert true\n", encoding="utf-8")
    return harness


def invoke(*args, report=""):
    out, err = StringIO(), StringIO()
    with (patch("sys.argv", [str(TOOL), *args]), patch("sys.stdin", StringIO(report)),
          redirect_stdout(out), redirect_stderr(err)):
        try:
            runpy.run_path(str(TOOL), run_name="__main__")
        except SystemExit as error:
            return SimpleNamespace(returncode=error.code, stdout=out.getvalue(), stderr=err.getvalue())
    return SimpleNamespace(returncode=0, stdout=out.getvalue(), stderr=err.getvalue())


def test_cut_refuses_cli_files_and_uses_checkout_harness(tmp_path):
    harness = write_checkout(tmp_path, "jira", JIRA_SOURCE)
    result = subprocess.run([sys.executable, str(TOOL), "cut", "jira"],
                            cwd=tmp_path, capture_output=True, text=True)
    assert result.returncode == 0, result.stderr
    assert result.stdout.splitlines() == ["", "class Fp {}", "return 1", "", "", "", "assert true"]
    bad = subprocess.run([sys.executable, str(TOOL), "cut", "jira", str(harness)],
                         cwd=tmp_path, capture_output=True, text=True)
    assert bad.returncode == 2
    assert "unrecognized arguments" in bad.stderr


def test_cut_retains_source_coordinates_and_appends_harness(tmp_path, monkeypatch):
    write_checkout(tmp_path, "confluence",
                   "import com.atlassian.SomeType\nimport java.util.regex.Matcher\n"
                   "import java.util.regex.Pattern\nclass Cfp {}\nclass Analyzer {}\n"
                   "class DecisionRead {}\n/*\n * Endpoint\n */\nappFootprint()\n")
    monkeypatch.chdir(tmp_path)
    result = invoke("cut", "confluence")
    assert result.returncode == 0, result.stderr
    assert result.stdout.splitlines() == [
        "", "import java.util.regex.Matcher", "import java.util.regex.Pattern",
        "class Cfp {}", "", "class DecisionRead {}", "", "", "", "", "assert true",
    ]


def test_report_maps_covered_and_missed_lines_without_counting_the_harness(tmp_path, monkeypatch):
    write_checkout(tmp_path, "jira", JIRA_SOURCE)
    monkeypatch.chdir(tmp_path)
    Path('ast.txt').touch()
    result = invoke("report", "jira", "--executable-lines", "ast.txt", report=(
        '<report><package name=""><sourcefile name="jiraDCappFootprint.groovy">'
        '<line nr="1" ci="1"/><line nr="2" ci="1" mb="1" cb="2"/>'
        '<line nr="3" ci="0"/><line nr="7" ci="1"/>'
        '</sourcefile></package></report>'
    ))
    assert result.returncode == 0, result.stderr
    file = ET.fromstring(result.stdout)
    assert file.attrib == {"path": "jira/jiraDCappFootprint.groovy"}
    assert [line.attrib for line in file] == [
        {"lineNumber": "2", "covered": "true", "branchesToCover": "3", "coveredBranches": "2"},
        {"lineNumber": "3", "covered": "false"},
    ]


def test_report_requires_executable_lines(tmp_path, monkeypatch):
    write_checkout(tmp_path, 'jira', JIRA_SOURCE)
    monkeypatch.chdir(tmp_path)
    result = invoke('report', 'jira', report=(
        '<report><package><sourcefile name="jiraDCappFootprint.groovy"/></package></report>'))
    assert result.returncode == 2
    assert '--executable-lines' in result.stderr
    assert not result.stdout


def test_report_counts_blanked_and_unloaded_source_lines(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    write_checkout(tmp_path, 'jira', JIRA_SOURCE + 'new PlatformType()\n')
    Path('ast.txt').write_text('2\n3\n7\n7\n', encoding='utf-8')
    unloaded = 'confluence/tools/Registry Probe.groovy'
    tracked = (unloaded, 'tools/New.groovy', 'tests/Example.groovy', 'confluence/tests/Example.groovy',
               'jira/tests/Example.groovy', 'shared/Extra.groovy', 'tools/Measured.groovy')
    for name in tracked:
        path = Path(name)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.touch()
    subprocess.run(['git', 'init', '-q'], check=True)
    subprocess.run(['git', 'add', '.'], check=True)
    result = invoke('unloaded', 'tools/Measured.groovy')
    assert result.returncode == 0, result.stderr
    assert result.stdout == unloaded + '\0shared/Extra.groovy\0tools/New.groovy\0'

    endpoint = invoke('report', 'jira', '--executable-lines', 'ast.txt', report=(
        '<report><package><sourcefile name="jiraDCappFootprint.groovy">'
        '<line nr="2" ci="1" mb="1" cb="2"/></sourcefile></package></report>'))
    extra = invoke('report-unloaded', unloaded, report='4\n4\n')
    assert endpoint.returncode == extra.returncode == 0, (endpoint.stderr, extra.stderr)
    files = ET.fromstring('<coverage>' + endpoint.stdout + extra.stdout + '</coverage>')
    assert [(file.get('path'), [row.attrib for row in file]) for file in files] == [
        ('jira/jiraDCappFootprint.groovy', [
            {'lineNumber': '2', 'covered': 'true', 'branchesToCover': '3', 'coveredBranches': '2'},
            {'lineNumber': '7', 'covered': 'false'},
        ]),
        (unloaded, [{'lineNumber': '4', 'covered': 'false'}]),
    ]
    assert invoke('report-unloaded', unloaded).stdout == ''
    Path('ast.txt').write_text('8\n', encoding='utf-8')
    invalid = invoke('report', 'jira', '--executable-lines', 'ast.txt', report=(
        '<report><package><sourcefile name="jiraDCappFootprint.groovy"/></package></report>'))
    assert invalid.returncode == 2
    assert 'executable line 8 is outside the original source' in invalid.stderr


def test_platform_measurement_wins_over_ast_fallback_per_canonical_line(tmp_path, monkeypatch):
    write_checkout(tmp_path, 'jira', JIRA_SOURCE + 'read()\nwrite()\naudit()\n')
    monkeypatch.chdir(tmp_path)
    executable = tmp_path / 'ast-lines.txt'
    executable.write_text('7\n8\n9\n', encoding='utf-8')
    platform = tmp_path / 'platform.xml'
    platform.write_text(
        '<report><package><sourcefile name="jiraDCappFootprint.groovy">'
        '<line nr="3" ci="0"/><line nr="7" ci="1" mb="2" cb="1"/>'
        '<line nr="8" ci="0" mb="2" cb="0"/>'
        '</sourcefile></package></report>', encoding='utf-8')
    result = invoke('report', 'jira', '--executable-lines', str(executable),
                    '--platform-report', str(platform), report=(
        '<report><package><sourcefile name="jiraDCappFootprint.groovy">'
        '<line nr="3" ci="1"/><line nr="9" ci="1"/>'
        '</sourcefile></package></report>'))
    assert result.returncode == 0, result.stderr
    file = ET.fromstring(result.stdout)
    assert file.attrib == {'path': 'jira/jiraDCappFootprint.groovy'}
    assert [row.attrib for row in file] == [
        {'lineNumber': '3', 'covered': 'true'},
        {'lineNumber': '7', 'covered': 'true', 'branchesToCover': '3', 'coveredBranches': '1'},
        {'lineNumber': '8', 'covered': 'false', 'branchesToCover': '2', 'coveredBranches': '0'},
        {'lineNumber': '9', 'covered': 'false'},
    ]


def test_missing_markers_fail_closed(tmp_path, monkeypatch):
    write_checkout(tmp_path, "jira", "class NotFp {}\n")
    monkeypatch.chdir(tmp_path)
    result = invoke("cut", "jira")
    assert result.returncode == 2
    assert "expected exactly one source marker" in result.stderr
    assert not result.stdout


def test_out_of_order_markers_fail_closed(tmp_path, monkeypatch):
    write_checkout(tmp_path, "jira", "/*\n * REST Endpoint\n */\nclass Fp {}\n")
    monkeypatch.chdir(tmp_path)
    result = invoke("cut", "jira")
    assert result.returncode == 2
    assert "source markers out of order" in result.stderr
    assert not result.stdout


def test_wrong_report_source_fails_closed(tmp_path, monkeypatch):
    write_checkout(tmp_path, "jira", JIRA_SOURCE)
    monkeypatch.chdir(tmp_path)
    Path('ast.txt').touch()
    result = invoke("report", "jira", "--executable-lines", "ast.txt", report="<report/>")
    assert result.returncode == 2
    assert "expected exactly one report entry" in result.stderr
    assert not result.stdout


def test_import_does_not_run_command_line():
    assert callable(runpy.run_path(str(TOOL))["main"])


def test_report_maps_a_directly_compiled_tool(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    source = Path('tools/Measured.groovy')
    source.write_text('if (args) println args[0]\n', encoding='utf-8')
    result = invoke('report-compiled', source.as_posix(), report=(
        '<report><package><sourcefile name="Measured.groovy">'
        '<line nr="1" ci="1" mb="1" cb="2"/></sourcefile></package></report>'))
    assert result.returncode == 0, result.stderr
    file = ET.fromstring(result.stdout)
    assert file.get('path') == source.as_posix()
    assert file[0].attrib == {'lineNumber': '1', 'covered': 'true', 'branchesToCover': '3', 'coveredBranches': '2'}


def test_original_and_shared_inputs_come_from_the_same_plan(tmp_path, monkeypatch, write_plan):
    monkeypatch.chdir(tmp_path)
    write_checkout(tmp_path, 'jira', JIRA_SOURCE)
    shared = 'shared/Counter.groovy'
    Path(shared).parent.mkdir()
    Path(shared).write_bytes(b'class Counter {}\n')
    write_plan(**{'jiraDCappFootprint.groovy': ['jira/jiraDCappFootprint.groovy', shared]})
    assert invoke('original', 'jira').stdout == JIRA_SOURCE + 'class Counter {}\n'
    assert invoke('shared').stdout == shared + '\n'
    assert (result := invoke('cut', 'jira')).returncode == 2
    assert 'crosses the offline cut boundary' in result.stderr
    Path('jira/jiraDCappFootprint.groovy').write_bytes(b'class Fp {}\n')
    Path('jira/Tail.groovy').write_bytes(b'/*\n * REST Endpoint\n */\n')
    write_plan(**{'jiraDCappFootprint.groovy': ['jira/jiraDCappFootprint.groovy', shared, 'jira/Tail.groovy']})
    cut = invoke('cut', 'jira')
    assert cut.stdout.splitlines() == ['class Fp {}', '', '', '', '', 'assert true']
    Path('ast.txt').write_text('2\n', encoding='utf-8')
    product = invoke('report', 'jira', '--executable-lines', 'ast.txt', report=(
        '<report><package><sourcefile name="jiraDCappFootprint.groovy"/></package></report>'))
    assert product.returncode == 0 and not product.stdout
    result = invoke('report-shared', report=(
        '<report><package><sourcefile name="Counter.groovy">'
        '<line nr="1" ci="1" mb="1" cb="1"/></sourcefile></package></report>'))
    file = ET.fromstring(result.stdout)
    assert file.get('path') == shared
    assert file[0].attrib == {'lineNumber': '1', 'covered': 'true', 'branchesToCover': '2', 'coveredBranches': '1'}


@pytest.mark.parametrize('product', ['jira', 'confluence'])
def test_platform_source_keeps_assembled_coordinates_without_the_offline_cut(tmp_path, monkeypatch,
                                                                           write_plan, product):
    name = f'{product}DCappFootprint.groovy'
    endpoint = f'{product}/{name}'
    shared = 'shared/Counter.groovy'
    tail = f'{product}/Platform.groovy'
    write_checkout(tmp_path, product, 'import vendor.Api\n')
    monkeypatch.chdir(tmp_path)
    Path(shared).parent.mkdir()
    Path(shared).write_bytes(b'class Counter {}\n')
    Path(tail).write_bytes(b'register { Api.read() }\n')
    write_plan(**{name: [endpoint, shared, tail]})
    source = invoke('platform-source', product)
    assert source.returncode == 0, source.stderr
    assert source.stdout == 'import vendor.Api\n\nregister { Api.read() }\n'
    result = platform_report(product, name, '<line nr="3" ci="1" mb="2" cb="2"/>')
    file = ET.fromstring(result.stdout)
    assert file.attrib == {'path': tail}
    assert file[0].attrib == {'lineNumber': '1', 'covered': 'true', 'branchesToCover': '4', 'coveredBranches': '2'}
    # A row from shared code belongs in the shared class report only.
    result = platform_report(product, name, '<line nr="2" ci="1"/>')
    assert result.returncode == 2
    assert 'shared/' in result.stderr
    assert not result.stdout


def platform_report(target, name, lines):
    return invoke('report-platform', target, report=(
        f'<report><package><sourcefile name="{name}">{lines}</sourcefile></package></report>'))


def test_platform_probe_report_keeps_misses_at_source_coordinates(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    probe = Path('confluence/tools/scriptRunnerRegistryProbe.groovy')
    probe.parent.mkdir(parents=True)
    probe.write_bytes(b'/* header */\nregister {\n  if (read()) return 1\n  return 0\n}\n')
    source = invoke('platform-source', 'probe')
    assert source.returncode == 0, source.stderr
    assert source.stdout == probe.read_text(encoding='utf-8')
    result = platform_report('probe', probe.name,
                             '<line nr="3" ci="1" mb="1" cb="1"/><line nr="4" ci="0"/>')
    assert result.returncode == 0, result.stderr
    file = ET.fromstring(result.stdout)
    assert file.attrib == {'path': probe.as_posix()}
    assert [line.attrib for line in file] == [
        {'lineNumber': '3', 'covered': 'true', 'branchesToCover': '2', 'coveredBranches': '1'},
        {'lineNumber': '4', 'covered': 'false'},
    ]


@pytest.mark.parametrize(('lines', 'message'), [
    ('', 'no executable rows'),
    ('<line nr="0" ci="1"/>', 'outside'),
    ('<line nr="4" ci="0"/>', 'outside'),
    ('<line nr="2" ci="1"/><line nr="2" ci="0"/>', 'duplicate'),
])
def test_platform_report_refuses_incomplete_or_ambiguous_input(tmp_path, monkeypatch, lines, message):
    write_checkout(tmp_path, 'jira', '// header\nregister()\nreturn 1\n')
    monkeypatch.chdir(tmp_path)
    result = platform_report('jira', 'jiraDCappFootprint.groovy', lines)
    assert result.returncode == 2
    assert message in result.stderr
    assert not result.stdout


def test_offline_runner_keeps_an_unexercised_branch_and_unions_shared_probes(tmp_path, write_plan):
    agent = os.getenv("JACOCO_AGENT_JAR", "")
    cli = os.getenv("JACOCO_CLI_JAR", "")
    if not (os.getenv("GROOVY_CP") and agent and cli):
        pytest.skip("requires the offline Groovy and JaCoCo toolchain")

    tools = tmp_path / "tools"
    shutil.copy2(TOOL, tools)
    shutil.copy2(TOOL.with_name('standalone-bootstrap.py'), tools)
    shutil.copy2(TOOL.with_name('executable-lines.groovy'), tools)
    checkout = TOOL.parent.parent
    for name in ('tests/executable-lines', 'tests/platform'):
        shutil.copytree(checkout / name, tmp_path / name)
    # The runner also measures the real registry probe, on the pinned vendor jars.
    probe_units = ['confluence/tools/scriptRunnerRegistryProbe.groovy', 'shared/SalCallback.groovy']
    for name in ('tools/run-probe-coverage.sh', 'tools/platform-jars.txt', *probe_units):
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(checkout / name, tmp_path / name)
    body = dedent("""\
        class Probe {
            static String classify(int count) {
                if (count > 0) {
                    return 'present'
                }
                return 'absent'
            }
        }
        """)
    sources = {
        "jira": "class Fp {}\n" + body + "/*\n * REST Endpoint\n */\n",
        "confluence": "import java.util.regex.Matcher\nimport java.util.regex.Pattern\n"
        "class Cfp {}\n" + body + "class Analyzer {}\nclass DecisionRead {}\n/*\n * Endpoint\n */\n",
    }
    expected_uncovered = {('confluence/tools/Unloaded.groovy', '4')}
    for product, source in sources.items():
        harness = write_checkout(tmp_path, product, source)
        extra = "assert SharedProbe.classify(1) == 'present'" if product == 'jira' else (
            "assert SharedProbe.classify(0) == 'absent'")
        harness.write_text("assert Probe.classify(1) == 'present'\n" + extra + '\n', encoding="utf-8")
        local = tmp_path / product / f'{product}DCappFootprint.groovy'
        before, after = source.split(body, 1)
        local.write_bytes(before.encode())
        (local.parent / 'Tail.groovy').write_bytes((body + after + 'new PlatformType()\n').encode())
        expected_uncovered.add((f'{product}/Tail.groovy', str((body + after).count('\n') + 1)))
    shared = tmp_path / 'shared/SharedProbe.groovy'
    shared.write_bytes(body.replace('class Probe', 'class SharedProbe').encode())
    write_plan(**{f'{p}DCappFootprint.groovy': [f'{p}/{p}DCappFootprint.groovy', 'shared/SharedProbe.groovy',
                                               'shared/SalCallback.groovy', f'{p}/Tail.groovy']
                  for p in sources}, **{'scriptRunnerRegistryProbe.groovy': probe_units})
    unloaded = tmp_path / 'confluence/tools/Unloaded.groovy'
    unloaded.write_text(dedent('''\
        import example.platform.MissingType
        class Unloaded {
            static final int CONSTANT = 42
            static final Object computed = new MissingType()
        }
        '''), encoding='utf-8')
    subprocess.run(['git', 'init', '-q', str(tmp_path)], check=True)
    subprocess.run(['git', 'add', '.'], cwd=tmp_path, check=True)

    report = tmp_path / "sonar.xml"
    subprocess.run(
        ["bash", str(TOOL.with_name("run-groovy-coverage.sh")), str(tmp_path / "work"),
         str(Path(agent).resolve()), str(Path(cli).resolve()), str(report)],
        cwd=tmp_path, check=True, timeout=300,
    )
    entries = ET.parse(report).findall('file')
    files = {node.get('path'): node for node in entries}
    assert len(entries) == len(files)
    probe_rows = list(files[probe_units[0]])
    # Conditions prove a platform measurement: the syntax tree fallback has none.
    assert any(row.get('branchesToCover') for row in probe_rows)
    extractor_rows = list(files['tools/executable-lines.groovy'])
    assert extractor_rows and any(row.get('branchesToCover') for row in extractor_rows)
    assert all(row.get('covered') == 'true' and row.get('branchesToCover') == row.get('coveredBranches')
               for row in extractor_rows)
    for file in entries:
        numbers = [line.get('lineNumber') for line in file]
        assert len(numbers) == len(set(numbers))
    no_branch_misses = {(path, line.get('lineNumber')) for path, file in files.items()
                        for line in file if line.get('covered') == 'false'
                        and line.get('branchesToCover') is None}
    assert expected_uncovered <= no_branch_misses
    assert [line.attrib for line in files['confluence/tools/Unloaded.groovy']] == [
        {'lineNumber': '4', 'covered': 'false'},
    ]
    assert not any('/tests/' in path for path in files)
    condition = body.splitlines().index("        if (count > 0) {") + 1
    absent = body.splitlines().index("        return 'absent'") + 1
    for product in sources:
        file = files[f"{product}/Tail.groovy"]
        branches = file.find(f"lineToCover[@lineNumber='{condition}']")
        assert branches is not None
        # For Groovy 3.0.21, indy emits one comparison and one jump on its
        # boolean result. Both bytecode branches retain a missed outcome.
        assert (branches.get("branchesToCover"), branches.get("coveredBranches")) == ("4", "2")
        missed_return = file.find(f"lineToCover[@lineNumber='{absent}']")
        assert missed_return is not None and missed_return.get("covered") == "false"
    union = files['shared/SharedProbe.groovy'].find(f"lineToCover[@lineNumber='{condition}']")
    assert union is not None
    assert (union.get('branchesToCover'), union.get('coveredBranches')) == ('4', '4')
