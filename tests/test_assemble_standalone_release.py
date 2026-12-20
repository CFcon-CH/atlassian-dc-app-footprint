"""Exercise release admission against an actual tagged Git tree."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

import pytest


ROOT = Path(__file__).resolve().parents[1]
PLAN = Path('tools/standalone-plan.json')
ASSEMBLE = Path('tools/assemble-standalone-release.sh')


@pytest.mark.skipif(sys.platform != 'linux', reason='release assembly uses Linux CLI tools')
@pytest.mark.parametrize('readme_state', ['current', 'stale tag', 'dirty checkout'])
def test_release_requires_readme_lockstep(tmp_path, readme_state):
    source = tmp_path / 'checkout'
    scratch = tmp_path / 'scratch'
    scratch.mkdir()
    plan = json.loads((ROOT / PLAN).read_bytes())
    paths = {PLAN, ASSEMBLE, Path('README.md'), Path('tools/standalone-bootstrap.py'),
             Path('tools/readme-version-lockstep.py'),
             *(Path(p) for parts in plan.values() for p in parts)}
    for path in paths:
        dest = source / path
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / path, dest)

    readme = source / 'README.md'
    current = readme.read_bytes()
    stale, count = re.subn(rb'(?<=\| Jira Data Center \| )\d+\.\d+(?= \|)', b'0.0', current)
    assert count == 1 and stale != current
    if readme_state == 'stale tag':
        readme.write_bytes(stale)

    env = {key: value for key, value in os.environ.items() if not key.startswith('GIT_')}
    env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM='1')

    def git(*args):
        subprocess.run(['git', *args], cwd=source, env=env, check=True, capture_output=True)

    git('init')
    git('add', '.')
    git('-c', 'user.name=Release Test', '-c', 'user.email=release@example.invalid',
        '-c', 'commit.gpgsign=false', 'commit', '-m', 'release fixture')
    git('tag', 'v9.9.9', 'HEAD')
    git('update-ref', 'refs/remotes/origin/main', 'HEAD')

    if readme_state == 'dirty checkout':
        readme.write_bytes(stale)

    result = subprocess.run(['bash', str(ASSEMBLE), str(scratch), 'v9.9.9'],
                            cwd=source, env=env, capture_output=True, text=True)
    bundle = scratch / 'bundle'
    if readme_state == 'current':
        assert result.returncode == 0, result.stdout + result.stderr
        assert {p.name for p in bundle.iterdir()} == set(plan) | {'SOURCES.txt', 'SHA256SUMS'}
        subprocess.run(['sha256sum', '-c', 'SHA256SUMS'], cwd=bundle, check=True)
    else:
        assert result.returncode == 1, result.stdout + result.stderr
        assert 'README.md' in result.stdout + result.stderr
        assert not bundle.exists()
    assert readme.read_bytes() == (current if readme_state == 'current' else stale)
