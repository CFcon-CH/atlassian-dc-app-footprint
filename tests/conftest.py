import json

import pytest


@pytest.fixture
def write_plan(tmp_path):
    def write(**products):
        plan = {
            'jiraDCappFootprint.groovy': ['jira/jiraDCappFootprint.groovy'],
            'confluenceDCappFootprint.groovy': ['confluence/confluenceDCappFootprint.groovy'],
            'scriptRunnerRegistryProbe.groovy': ['confluence/tools/scriptRunnerRegistryProbe.groovy'],
        }
        plan.update(products)
        path = tmp_path / 'tools/standalone-plan.json'
        path.parent.mkdir(exist_ok=True)
        path.write_text(json.dumps(plan), encoding='utf-8')
    return write