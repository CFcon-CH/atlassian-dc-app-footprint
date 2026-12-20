"""The production source layout is the sole input of the standalone build."""
from hashlib import sha256
import json
from pathlib import Path
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / 'tools/standalone-bootstrap.py'
FROZEN = {
    'jiraDCappFootprint.groovy': 'afbf1ffcc2b6452ff0728e4d65af260b0214dbccc54b5d3f1b1d38d181dcd7c5',
    'confluenceDCappFootprint.groovy': 'b7ea3894109df2e3e7a62046b0037709cb96e81558980fb77bd23d9b2aa41f38',
    'scriptRunnerRegistryProbe.groovy': 'c2e19181835148636768014420cbe63616f7e124de28d9fdd70a9d660782e545',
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
    assert shared[0] == shared[1] == {f'shared/{name}.groovy' for name in (
        'ImpactPolicy', 'ImpactDimension', 'ImpactAssessment', 'DecisionRead', 'ExportOutcome',
    )}
    assert not shared[2]


def test_legacy_endpoint_paths_are_canonical_tails_not_deployable_copies():
    plan = json.loads((ROOT / 'tools/standalone-plan.json').read_bytes())
    for product in ('jira', 'confluence'):
        name = f'{product}DCappFootprint.groovy'
        tail = f'{product}/{name}'
        assert plan[name][-1] == tail
        assert len(plan[name]) > 1
        assert sha256((ROOT / tail).read_bytes()).hexdigest() != FROZEN[name]
    probe = 'scriptRunnerRegistryProbe.groovy'
    assert plan[probe] == [f'confluence/tools/{probe}']