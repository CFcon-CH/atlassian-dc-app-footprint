"""Exercise the assembled artifacts against recording SAL and page-write fixtures."""
import os
from pathlib import Path
import subprocess
import sys

import pytest

ROOT = Path(__file__).resolve().parents[1]
RENDER = Path(__file__).with_name('contracts') / 'render.py'


@pytest.fixture(scope='module')
def contracts(tmp_path_factory):
    groovy = os.getenv('GROOVY_CP')
    if not groovy:
        pytest.skip('requires the pinned Groovy toolchain')
    work = tmp_path_factory.mktemp('artifact-contracts')
    bundle = work / 'bundle'
    subprocess.run([sys.executable, str(ROOT / 'tools/standalone-bootstrap.py'), str(ROOT), str(bundle)],
                   check=True, timeout=20)
    generated = work / 'contracts'
    subprocess.run([sys.executable, str(RENDER), str(bundle), str(generated)], check=True, timeout=20)
    return groovy, generated


@pytest.mark.parametrize('script,label,expected', [
    ('confluence-sal', 'appFootprint-callback', 'SAL contract passed for appFootprint-callback'),
    ('probe-sal', 'scriptRunnerRegistryProbe-callback', 'SAL contract passed for scriptRunnerRegistryProbe-callback'),
    ('jira-page', '', 'Jira REST write and parent determination passed'),
    ('confluence-page', '', 'Confluence local save, move and parent determination passed'),
])
def test_assembled_artifact_contract(contracts, script, label, expected):
    groovy, generated = contracts
    result = subprocess.run(['java', '-Dfile.encoding=UTF-8', '-cp', groovy, 'groovy.ui.GroovyMain',
                             str(generated / f'{script}.groovy'), label],
                            capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, result.stderr
    assert result.stdout.strip() == expected
