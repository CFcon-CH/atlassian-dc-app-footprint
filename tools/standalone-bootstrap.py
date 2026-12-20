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

# SHA-256 of exact blobs at a08b27544bf25f2138128223d2f5553fefef31eb.
# Keep this independent of the working copy and the assembly plan below.
FROZEN = {
    JIRA: 'afbf1ffcc2b6452ff0728e4d65af260b0214dbccc54b5d3f1b1d38d181dcd7c5',
    CONFLUENCE: 'b7ea3894109df2e3e7a62046b0037709cb96e81558980fb77bd23d9b2aa41f38',
    PROBE: 'c2e19181835148636768014420cbe63616f7e124de28d9fdd70a9d660782e545',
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
