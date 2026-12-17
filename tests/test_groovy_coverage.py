from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
import runpy
import subprocess
import sys
from types import SimpleNamespace
from unittest.mock import patch
from xml.etree import ElementTree as ET


TOOL = Path(__file__).resolve().parents[1] / "tools" / "groovy-coverage.py"
JIRA_SOURCE = "// header\nclass Fp {}\nreturn 1\n/*\n * REST Endpoint\n */\n"


def write_checkout(tmp_path, product, text):
    endpoint = tmp_path / product / f"{product}DCappFootprint.groovy"
    harness = endpoint.parent / "tests" / f"{product}DCappFootprint.tests.groovy"
    harness.parent.mkdir(parents=True, exist_ok=True)
    endpoint.write_text(text, encoding="utf-8")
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
    result = invoke("report", "jira", report=(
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
    result = invoke("report", "jira", report="<report/>")
    assert result.returncode == 2
    assert "expected exactly one report entry" in result.stderr
    assert not result.stdout


def test_import_does_not_run_command_line():
    assert callable(runpy.run_path(str(TOOL))["main"])
