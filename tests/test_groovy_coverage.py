from pathlib import Path
from contextlib import redirect_stderr
from io import StringIO
import runpy
from types import SimpleNamespace
from unittest.mock import patch
from xml.etree import ElementTree as ET


TOOL = Path(__file__).resolve().parents[1] / "tools" / "groovy-coverage.py"


def invoke(*args):
    stderr = StringIO()
    with patch("sys.argv", [str(TOOL), *map(str, args)]), redirect_stderr(stderr):
        try:
            runpy.run_path(str(TOOL), run_name="__main__")
        except SystemExit as error:
            return SimpleNamespace(returncode=error.code, stderr=stderr.getvalue())
    return SimpleNamespace(returncode=0, stderr=stderr.getvalue())


def test_cut_retains_source_coordinates_and_appends_harness(tmp_path):
    source = tmp_path / "confluenceDCappFootprint.groovy"
    source.write_text(
        "import com.atlassian.SomeType\nimport java.util.regex.Matcher\n"
        "import java.util.regex.Pattern\nclass Cfp {}\nclass Analyzer {}\n"
        "class DecisionRead {}\n/*\n * Endpoint\n */\nappFootprint()\n", encoding="utf-8",
    )
    harness = tmp_path / "offline.groovy"
    harness.write_text("assert true\n", encoding="utf-8")
    cut = tmp_path / "cut" / source.name
    cut.parent.mkdir()
    result = invoke("cut", "confluence", source, harness, cut)
    assert result.returncode == 0, result.stderr
    assert cut.read_text(encoding="utf-8").splitlines() == [
        "", "import java.util.regex.Matcher", "import java.util.regex.Pattern",
        "class Cfp {}", "", "class DecisionRead {}", "", "", "", "", "assert true",
    ]


def test_report_maps_covered_and_missed_lines_without_counting_the_harness(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    cut = tmp_path / "jiraDCappFootprint.groovy"
    cut.write_text("\nclass Fp {}\n// unused\nreturn 1\nassert true\n", encoding="utf-8")
    source = Path("jira") / cut.name
    source.parent.mkdir()
    source.write_text("// platform-only\nclass Fp {}\n// unused\nreturn 1\n", encoding="utf-8")
    jacoco = tmp_path / "jacoco.xml"
    jacoco.write_text(
        '<report><package name=""><sourcefile name="jiraDCappFootprint.groovy">'
        '<line nr="1" ci="1"/><line nr="2" ci="1" mb="1" cb="2"/>'
        '<line nr="4" ci="0"/><line nr="5" ci="1"/>'
        '</sourcefile></package></report>', encoding="utf-8",
    )
    output = tmp_path / "sonar.xml"
    result = invoke("report", output, source, cut, jacoco)
    assert result.returncode == 0, result.stderr
    coverage = ET.parse(output).getroot()
    file, = coverage
    assert coverage.attrib == {"version": "1"}
    assert file.attrib == {"path": f"jira/{cut.name}"}
    assert [line.attrib for line in file] == [
        {"lineNumber": "2", "covered": "true", "branchesToCover": "3", "coveredBranches": "2"},
        {"lineNumber": "4", "covered": "false"},
    ]


def test_missing_markers_fail_closed(tmp_path):
    source = tmp_path / "jiraDCappFootprint.groovy"
    source.write_text("class NotFp {}\n", encoding="utf-8")
    target = tmp_path / "cut.groovy"
    result = invoke("cut", "jira", source, source, target)
    assert result.returncode != 0
    assert "expected exactly one source marker" in result.stderr
    assert not target.exists()


def test_jira_cut_and_out_of_order_markers(tmp_path):
    source = tmp_path / "jiraDCappFootprint.groovy"
    harness = tmp_path / "offline.groovy"
    harness.write_text("assert true\n", encoding="utf-8")
    target = tmp_path / "cut.groovy"
    source.write_text("// header\nclass Fp {}\n/*\n * REST Endpoint\n */\n", encoding="utf-8")
    result = invoke("cut", "jira", source, harness, target)
    assert result.returncode == 0, result.stderr
    assert target.read_text(encoding="utf-8").splitlines() == ["", "class Fp {}", "", "", "", "assert true"]
    source.write_text("/*\n * REST Endpoint\n */\nclass Fp {}\n", encoding="utf-8")
    result = invoke("cut", "jira", source, harness, target)
    assert result.returncode == 2
    assert "source markers out of order" in result.stderr


def test_wrong_report_source_fails_closed(tmp_path):
    cut = tmp_path / "a.groovy"
    cut.write_text("", encoding="utf-8")
    jacoco = tmp_path / "jacoco.xml"
    jacoco.write_text("<report/>", encoding="utf-8")
    output = tmp_path / "sonar.xml"
    result = invoke("report", output, cut, cut, jacoco)
    assert result.returncode != 0
    assert "expected exactly one report entry" in result.stderr
    assert not output.exists()


def test_import_does_not_run_command_line():
    assert callable(runpy.run_path(str(TOOL))["main"])
