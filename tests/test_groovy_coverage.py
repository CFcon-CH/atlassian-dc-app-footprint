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


def test_offline_runner_keeps_an_unexercised_branch(tmp_path):
    agent = os.getenv("JACOCO_AGENT_JAR", "")
    cli = os.getenv("JACOCO_CLI_JAR", "")
    if not (os.getenv("GROOVY_CP") and agent and cli):
        pytest.skip("requires the offline Groovy and JaCoCo toolchain")

    tools = tmp_path / "tools"
    tools.mkdir()
    shutil.copy2(TOOL, tools)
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
    for product, source in sources.items():
        harness = write_checkout(tmp_path, product, source)
        harness.write_text("assert Probe.classify(1) == 'present'\n", encoding="utf-8")

    report = tmp_path / "sonar.xml"
    subprocess.run(
        ["bash", str(TOOL.with_name("run-groovy-coverage.sh")), str(tmp_path / "work"),
         str(Path(agent).resolve()), str(Path(cli).resolve()), str(report)],
        cwd=tmp_path, check=True, timeout=60,
    )
    files = {node.get("path"): node for node in ET.parse(report).findall("file")}
    for product, source in sources.items():
        file = files[f"{product}/{product}DCappFootprint.groovy"]
        condition = source.splitlines().index("        if (count > 0) {") + 1
        absent = source.splitlines().index("        return 'absent'") + 1
        branches = file.find(f"lineToCover[@lineNumber='{condition}']")
        assert branches is not None
        # For Groovy 3.0.21, indy emits one comparison and one jump on its
        # boolean result. Both bytecode branches retain a missed outcome.
        assert (branches.get("branchesToCover"), branches.get("coveredBranches")) == ("4", "2")
        missed_return = file.find(f"lineToCover[@lineNumber='{absent}']")
        assert missed_return is not None and missed_return.get("covered") == "false"
