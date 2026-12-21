"""The production source layout is the sole input of the standalone build."""
from hashlib import sha256
import json
from pathlib import Path
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / 'tools/standalone-bootstrap.py'
FROZEN = {
    'jiraDCappFootprint.groovy': 'd1238e9c26c7ed79b0214b791f357049b97c384431309228f6522afcef758610',
    'confluenceDCappFootprint.groovy': 'ce7ec3d1e77d6e7716ffcd5bb391cb7f24928c41ed53d92bc65604f38f51bd1a',
    'scriptRunnerRegistryProbe.groovy': '6789282ceed72bcf5d9a965860c0e0d49e08d25a9e58159a2cad3d8f2030f0f3',
}


def test_exact_release_is_assembled_from_canonical_inputs_only(tmp_path):
    output = tmp_path / 'assembled'
    subprocess.run([sys.executable, str(TOOL), str(ROOT), str(output)], check=True)
    shared = []
    for name, digest in FROZEN.items():
        payload = (output / name).read_bytes()
        assert sha256(payload).hexdigest() == digest
        origins = json.loads((output / f'{name}.map.json').read_bytes())
        seen = {path: (ROOT / path).read_bytes().splitlines(keepends=True) for path, _ in origins}
        assert len(origins) == payload.count(b'\n')
        assert b''.join(seen[path][line - 1] for path, line in origins) == payload
        shared.append({path for path in seen if path.startswith('shared/')})
    assert shared[0] == {f'shared/{name}.groovy' for name in (
        'ImpactPolicy', 'ImpactDimension', 'ImpactAssessment', 'DecisionRead', 'ExportOutcome', 'PageExportPolicy',
        'FootprintDiagnostics',
    )}
    assert shared[1] == shared[0] | shared[2]
    assert shared[2] == {'shared/SalCallback.groovy'}


def test_legacy_endpoint_paths_are_canonical_tails_not_deployable_copies():
    plan = json.loads((ROOT / 'tools/standalone-plan.json').read_bytes())
    for product in ('jira', 'confluence'):
        name = f'{product}DCappFootprint.groovy'
        tail = f'{product}/{name}'
        assert plan[name][-1] == tail
        assert len(plan[name]) > 1
        assert sha256((ROOT / tail).read_bytes()).hexdigest() != FROZEN[name]
    probe = 'scriptRunnerRegistryProbe.groovy'
    tail = f'confluence/tools/{probe}'
    assert plan[probe] == [tail, 'shared/SalCallback.groovy']
    assert sha256((ROOT / tail).read_bytes()).hexdigest() != FROZEN[probe]