"""Assemble the three standalone scripts from ordered, canonical source units."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import re
import sys

JIRA = 'jiraDCappFootprint.groovy'
CONFLUENCE = 'confluenceDCappFootprint.groovy'
PROBE = 'scriptRunnerRegistryProbe.groovy'

# Intentional byte changes: share the export parser, response policy and
# diagnostics, and use explicit iterators in the shared traversal. The registry
# probe is 0.3: quoted names, and no verdict of absence from a partial search.
# Jira's archived-evidence fallback uses the Java 8 Optional API.
# Keep this independent of the working copy and the assembly plan below.
FROZEN = {
    JIRA: '5da21d9c4a1343974878fe96df18214a6890676fa5f30c97545ba7c7ac4d7105',
    CONFLUENCE: 'fbd1c360c8726877981ec165e05a895fd7b8d93ab1a668d51300c3ff4bdc671f',
    PROBE: 'a37c38cd8b839c9e2faa3c1e6fbfff4dba8405425eba1cd3c7304fba3ed78c62',
}

PLAN = Path('tools/standalone-plan.json')
UNIT_PATH = re.compile(r'(?:[A-Za-z0-9_-]+/)+[A-Za-z0-9_-]+\.groovy')


def load_plan(root):
    plan = json.loads((root / PLAN).read_bytes())
    if not isinstance(plan, dict) or plan.keys() != FROZEN.keys():
        raise ValueError('assembly plan must name exactly the three standalone scripts')
    for name, paths in plan.items():
        if not isinstance(paths, list) or not paths:
            raise ValueError(f'{name}: expected an ordered, nonempty list of source units')
        if any(not isinstance(path, str) or not UNIT_PATH.fullmatch(path) for path in paths):
            raise ValueError(f'{name}: invalid source unit path')
        if len(set(paths)) != len(paths):
            raise ValueError(f'{name}: duplicate source unit')
    return plan


def compose(root, paths, *, overrides=None):
    """Return exact bytes and a 1-based origin for each output line."""
    payload = []
    origins = []
    for path in paths:
        source = (root / path).resolve()
        if not source.is_relative_to(root):
            raise ValueError(f'{path}: source unit is outside the checkout')
        data = overrides[path] if overrides and path in overrides else source.read_bytes()
        if not data.endswith(b'\n') or b'\r' in data:
            raise ValueError(f'{path}: expected LF-terminated source')
        payload.append(data)
        origins.extend((path, n) for n in range(1, data.count(b'\n') + 1))
    return b''.join(payload), origins


def build(root, output):
    root, output = root.resolve(), output.resolve()
    if output.is_relative_to(root):
        raise ValueError('output must be outside the checkout')
    bundle = {}
    for name, paths in load_plan(root).items():
        payload, origins = compose(root, paths)
        if sha256(payload).hexdigest() != FROZEN[name]:
            raise ValueError(f'{name}: assembly differs from frozen script')
        bundle[name] = (payload, origins)
    if output.exists():
        raise ValueError(f'output already exists: {output}')
    output.mkdir()
    for name, (payload, origins) in bundle.items():
        (output / name).write_bytes(payload)
        (output / f'{name}.map.json').write_text(
            json.dumps(origins, separators=(',', ':')) + '\n', encoding='utf-8', newline='\n'
        )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('checkout', type=Path)
    parser.add_argument('output', type=Path, help='new directory outside the checkout')
    args = parser.parse_args()
    try:
        build(args.checkout, args.output)
    except (OSError, ValueError) as exc:
        print(f'Bootstrap failed: {exc}', file=sys.stderr)
        sys.exit(1)


if __name__ == '__main__':
    main()
