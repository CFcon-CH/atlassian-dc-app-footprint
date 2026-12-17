"""Exercise the actual lockstep CLI against disposable checkouts."""

from pathlib import Path
import runpy
import sys

import pytest


SCRIPT = Path(__file__).resolve().parents[1] / "tools" / "readme-version-lockstep.py"
JIRA = "| [jiraDCappFootprint.groovy](jira/jiraDCappFootprint.groovy) | Jira | 3.11 |\n"
CONFLUENCE = "| confluenceDCappFootprint.groovy | Confluence | 2.19 |\n"


@pytest.fixture
def checkout(tmp_path, monkeypatch):
    # Redirect only the script location; exercise path validation and I/O against
    # real files in a disposable checkout while measuring the production source.
    resolve = Path.resolve
    monkeypatch.setattr(Path, "resolve", lambda path, *args, **kwargs:
                        tmp_path / "tools" / SCRIPT.name if path == SCRIPT
                        else resolve(path, *args, **kwargs))
    readme = tmp_path / "README.md"
    readme.write_bytes((JIRA + CONFLUENCE).encode("utf-8"))
    return SCRIPT, readme


def invoke(monkeypatch, script, *args):
    monkeypatch.setattr(sys, "argv", [str(script), *map(str, args)])
    runpy.run_path(str(script), run_name="__main__")


def test_updates_both_rows_without_altering_other_text(checkout, monkeypatch, capsys):
    script, readme = checkout
    extra = "\nCaf\u00e9: keep 3.11 and 2.19 in this paragraph.\n"
    readme.write_bytes((JIRA + CONFLUENCE + extra).replace("\n", "\r\n").encode("utf-8"))
    invoke(monkeypatch, script, readme, "3.12", "2.20")
    assert readme.read_bytes() == (JIRA.replace("3.11", "3.12")
                                   + CONFLUENCE.replace("2.19", "2.20")
                                   + extra).encode("utf-8")
    assert "version table updated" in capsys.readouterr().out


@pytest.mark.parametrize("from_tools", [False, True])
def test_current_relative_readme_is_not_rewritten(checkout, monkeypatch, capsys, from_tools):
    script, readme = checkout
    (readme.parent / "tools").mkdir()
    monkeypatch.chdir(readme.parent / "tools" if from_tools else readme.parent)
    relative_readme = "../README.md" if from_tools else "README.md"
    original = readme.read_bytes().replace(b"\n", b"\r\n")
    readme.write_bytes(original)
    invoke(monkeypatch, script, relative_readme, "3.11", "2.19")
    assert readme.read_bytes() == original
    assert "already in step" in capsys.readouterr().out


def test_publication_notice_is_preserved(checkout, monkeypatch, capsys):
    script, readme = checkout
    notice = "The endpoints are not in this repository yet.\n"
    readme.write_bytes((JIRA + CONFLUENCE + notice).encode("utf-8"))
    invoke(monkeypatch, script, readme, "3.12", "2.20")
    assert readme.read_text(encoding="utf-8").endswith(notice)
    assert "REMINDER" in capsys.readouterr().out


@pytest.mark.parametrize(("row", "missing"), [
    (JIRA, "confluenceDCappFootprint.groovy"),
    (CONFLUENCE, "jiraDCappFootprint.groovy"),
])
def test_missing_row_leaves_readme_unchanged(checkout, monkeypatch, capsys, row, missing):
    script, readme = checkout
    original = row.encode("utf-8")
    readme.write_bytes(original)
    with pytest.raises(SystemExit) as error:
        invoke(monkeypatch, script, readme, "3.12", "2.20")
    assert error.value.code == 1
    assert missing in capsys.readouterr().err
    assert readme.read_bytes() == original


def test_wrong_argument_count_prints_usage(checkout, monkeypatch, capsys):
    script, _ = checkout
    with pytest.raises(SystemExit) as error:
        invoke(monkeypatch, script)
    assert error.value.code == 2
    assert "Usage:" in capsys.readouterr().err


def test_non_checkout_readme_is_rejected(checkout, monkeypatch, capsys):
    script, readme = checkout
    other = readme.parent / "other" / "README.md"
    other.parent.mkdir()
    original = readme.read_bytes()
    other.write_bytes(original)
    with pytest.raises(SystemExit) as error:
        invoke(monkeypatch, script, other, "3.12", "2.20")
    assert error.value.code == 2
    assert "checkout's README.md" in capsys.readouterr().err
    assert other.read_bytes() == original


def test_symlinked_checkout_readme_is_rejected(checkout, monkeypatch, capsys):
    script, readme = checkout
    target = readme.rename(readme.with_name("other.md"))
    original = target.read_bytes()
    try:
        readme.symlink_to(target)
    except OSError as error:
        if sys.platform != "win32" or getattr(error, "winerror", None) != 1314:
            raise
        # Windows without Developer Mode disallows symlink creation. Verify the CLI's
        # rejection policy there; Linux CI also exercises the filesystem behavior.
        is_symlink = Path.is_symlink
        monkeypatch.setattr(Path, "is_symlink", lambda path: path == readme or is_symlink(path))
    with pytest.raises(SystemExit) as error:
        invoke(monkeypatch, script, readme, "3.12", "2.20")
    assert error.value.code == 2
    assert "checkout's README.md" in capsys.readouterr().err
    assert target.read_bytes() == original


def test_import_does_not_run_cli():
    assert callable(runpy.run_path(str(SCRIPT))["main"])
