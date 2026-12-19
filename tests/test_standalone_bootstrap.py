"""Migration guard: three exact deployables, no generated files in the checkout."""

import json
from pathlib import Path
import runpy
import sys

import pytest

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / 'tools' / 'standalone-bootstrap.py'
JIRA = Path('jira/jiraDCappFootprint.groovy')
CONFLUENCE = Path('confluence/confluenceDCappFootprint.groovy')
PROBE = Path('confluence/tools/scriptRunnerRegistryProbe.groovy')
SOURCES = (JIRA, CONFLUENCE, PROBE)


def invoke(monkeypatch, source, output):
    assert SCRIPT.is_file(), 'The standalone bootstrap CLI has not been implemented'
    monkeypatch.setattr(sys, 'argv', [str(SCRIPT), str(source), str(output)])
    runpy.run_path(str(SCRIPT), run_name='__main__')


def test_bundle_is_reproducible_with_complete_origins(tmp_path, monkeypatch):
    a, b = tmp_path / 'a', tmp_path / 'b'
    invoke(monkeypatch, ROOT, a)
    invoke(monkeypatch, ROOT, b)
    expected_names = {p.name + suffix for p in SOURCES for suffix in ('', '.map.json')}
    assert {p.name for p in a.iterdir()} == {p.name for p in b.iterdir()} == expected_names
    for name in expected_names:
        assert (a / name).read_bytes() == (b / name).read_bytes()
    for path in SOURCES:
        direct = (ROOT / path).read_bytes()
        assert (a / path.name).read_bytes() == direct
        expected_origins = [[path.as_posix(), n] for n in range(1, direct.count(b'\n') + 1)]
        if path == PROBE:
            for n in range(185, 204):
                if n != 193:  # This entire label line still belongs to the registry adapter.
                    expected_origins[n - 1] = [CONFLUENCE.as_posix(), n + 1331]
        assert json.loads((a / (path.name + '.map.json')).read_bytes()) == expected_origins


@pytest.mark.parametrize('path', SOURCES)
def test_changed_direct_file_cannot_be_released(tmp_path, monkeypatch, capsys, path):
    source = tmp_path / 'checkout'
    for direct in SOURCES:
        copy = source / direct
        copy.parent.mkdir(parents=True, exist_ok=True)
        copy.write_bytes((ROOT / direct).read_bytes())
    with (source / path).open('ab') as stream:
        stream.write(b'// changed direct file\n')
    output = tmp_path / 'bundle'
    with pytest.raises(SystemExit, match='1'):
        invoke(monkeypatch, source, output)
    assert f'{path.as_posix()}: differs from frozen bootstrap source' in capsys.readouterr().err
    assert not output.exists()


def test_missing_direct_file_prevents_output(tmp_path, monkeypatch, capsys):
    output = tmp_path / 'bundle'
    with pytest.raises(SystemExit, match='1'):
        invoke(monkeypatch, tmp_path / 'missing-checkout', output)
    assert JIRA.name in capsys.readouterr().err
    assert not output.exists()


def test_refuses_output_inside_input_tree(monkeypatch, capsys):
    with pytest.raises(SystemExit, match='1'):
        invoke(monkeypatch, ROOT, ROOT / 'bundle')
    assert 'outside the checkout' in capsys.readouterr().err


def test_refuses_overwriting_existing_bundle(tmp_path, monkeypatch, capsys):
    output = tmp_path / 'bundle'
    output.mkdir()
    marker = output / JIRA.name
    marker.write_bytes(b'prior bundle')
    with pytest.raises(SystemExit, match='1'):
        invoke(monkeypatch, ROOT, output)
    assert 'already exists' in capsys.readouterr().err
    assert marker.read_bytes() == b'prior bundle'


def test_swapped_shared_ranges_cannot_be_released(tmp_path, monkeypatch, capsys):
    cli = runpy.run_path(str(SCRIPT))
    plan = cli['PLAN'][PROBE.as_posix()]
    plan[1], plan[3] = plan[3], plan[1]
    output = tmp_path / 'bundle'
    monkeypatch.setattr(sys, 'argv', [str(SCRIPT), str(ROOT), str(output)])
    with pytest.raises(SystemExit, match='1'):
        cli['main']()
    assert f'{PROBE.as_posix()}: assembly differs from direct source' in capsys.readouterr().err
    assert not output.exists()
