"""Freeze, deterministic assembly, and fail-closed release admission."""
import json
from pathlib import Path
import runpy
import shutil
import sys

import pytest

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / 'tools/standalone-bootstrap.py'
PLAN = Path('tools/standalone-plan.json')
NAMES = tuple(json.loads((ROOT / PLAN).read_bytes()))


def invoke(monkeypatch, source, output):
    monkeypatch.setattr(sys, 'argv', [str(SCRIPT), str(source), str(output)])
    runpy.run_path(str(SCRIPT), run_name='__main__')


def test_bundle_is_reproducible_with_complete_origins(tmp_path, monkeypatch):
    a, b = tmp_path / 'a', tmp_path / 'b'
    invoke(monkeypatch, ROOT, a)
    invoke(monkeypatch, ROOT, b)
    expected = {name + suffix for name in NAMES for suffix in ('', '.map.json')}
    assert {p.name for p in a.iterdir()} == {p.name for p in b.iterdir()} == expected
    for name in expected:
        assert (a / name).read_bytes() == (b / name).read_bytes()


@pytest.fixture
def checkout(tmp_path):
    source = tmp_path / 'checkout'
    plan = json.loads((ROOT / PLAN).read_bytes())
    for path in {PLAN, *(Path(p) for paths in plan.values() for p in paths)}:
        copy = source / path
        copy.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / path, copy)
    return source, plan


def assert_refused(monkeypatch, capsys, source, output, reason):
    with pytest.raises(SystemExit, match='1'):
        invoke(monkeypatch, source, output)
    assert reason in capsys.readouterr().err
    assert not output.exists()


@pytest.mark.parametrize('name', NAMES)
def test_changed_source_cannot_be_released(checkout, tmp_path, monkeypatch, capsys, name):
    source, plan = checkout
    local = next(unit for unit in plan[name] if not unit.startswith('shared/'))
    with (source / local).open('ab') as stream:
        stream.write(b'// changed canonical unit\n')
    assert_refused(monkeypatch, capsys, source, tmp_path / 'bundle',
                   f'{name}: assembly differs from frozen script')


def test_changed_shared_source_cannot_be_released(checkout, tmp_path, monkeypatch, capsys):
    source, plan = checkout
    first_product = NAMES[0]
    shared = next(unit for unit in plan[first_product] if unit.startswith('shared/'))
    with (source / shared).open('ab') as stream:
        stream.write(b'// changed shared unit\n')
    assert_refused(monkeypatch, capsys, source, tmp_path / 'bundle',
                   f'{first_product}: assembly differs from frozen script')


def test_missing_unit_prevents_output(checkout, tmp_path, monkeypatch, capsys):
    source, plan = checkout
    missing = plan[NAMES[0]][0]
    (source / missing).unlink()
    assert_refused(monkeypatch, capsys, source, tmp_path / 'bundle', Path(missing).name)


def test_non_lf_input_prevents_output(checkout, tmp_path, monkeypatch, capsys):
    source, plan = checkout
    (source / plan[NAMES[0]][0]).write_bytes(b'not newline terminated')
    assert_refused(monkeypatch, capsys, source, tmp_path / 'bundle', 'expected LF-terminated source')


def test_refuses_output_inside_input_tree(monkeypatch, capsys):
    assert_refused(monkeypatch, capsys, ROOT, ROOT / 'bundle', 'outside the checkout')


def test_refuses_overwriting_existing_bundle(tmp_path, monkeypatch, capsys):
    output = tmp_path / 'bundle'
    output.mkdir()
    marker = output / NAMES[0]
    marker.write_bytes(b'prior bundle')
    with pytest.raises(SystemExit, match='1'):
        invoke(monkeypatch, ROOT, output)
    assert 'already exists' in capsys.readouterr().err
    assert marker.read_bytes() == b'prior bundle'


def test_swapped_source_units_cannot_be_released(checkout, tmp_path, monkeypatch, capsys):
    source, plan = checkout
    plan[NAMES[0]][:2] = reversed(plan[NAMES[0]][:2])
    (source / PLAN).write_text(json.dumps(plan), encoding='utf-8')
    assert_refused(monkeypatch, capsys, source, tmp_path / 'bundle', 'assembly differs from frozen script')


@pytest.mark.parametrize('bad,reason', [
    (None, 'must name exactly'),
    ({}, 'must name exactly'),
    ('jira/src/Part1.groovy', 'expected an ordered, nonempty list'),
    ([], 'expected an ordered, nonempty list'),
    ([None], 'invalid source unit path'),
    (['../evil.groovy'], 'invalid source unit path'),
    (['jira/a.groovy', 'jira/a.groovy'], 'duplicate source unit'),
])
def test_invalid_plans_are_refused(checkout, tmp_path, monkeypatch, capsys, bad, reason):
    source, plan = checkout
    if bad is None or bad == {}:
        plan = bad
    else:
        plan[NAMES[0]] = bad
    (source / PLAN).write_text(json.dumps(plan), encoding='utf-8')
    assert_refused(monkeypatch, capsys, source, tmp_path / 'bundle', reason)


def test_symlink_to_external_source_is_refused(checkout, tmp_path, monkeypatch, capsys):
    source, plan = checkout
    unit = source / plan[NAMES[0]][0]
    external = tmp_path / unit.name
    unit.rename(external)
    try:
        unit.symlink_to(external)
    except OSError as error:
        pytest.skip(f'cannot create a symbolic link: {error}')
    assert_refused(monkeypatch, capsys, source, tmp_path / 'bundle', 'source unit is outside the checkout')
