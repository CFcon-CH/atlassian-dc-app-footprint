"""Build the frozen first release while the three direct scripts remain tracked."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import sys

JIRA = 'jira/jiraDCappFootprint.groovy'
CONFLUENCE = 'confluence/confluenceDCappFootprint.groovy'
PROBE = 'confluence/tools/scriptRunnerRegistryProbe.groovy'

# SHA-256 of exact blobs at a08b27544bf25f2138128223d2f5553fefef31eb.
# Keep this independent of the working copy and the assembly plan below.
FROZEN = {
    JIRA: 'afbf1ffcc2b6452ff0728e4d65af260b0214dbccc54b5d3f1b1d38d181dcd7c5',
    CONFLUENCE: 'b7ea3894109df2e3e7a62046b0037709cb96e81558980fb77bd23d9b2aa41f38',
    PROBE: 'c2e19181835148636768014420cbe63616f7e124de28d9fdd70a9d660782e545',
}

# 1-based, half-open source ranges. The Confluence direct file temporarily
# owns the shared callback; the registry's distinct label line stays local.
# Do not add another Groovy copy before the direct paths can be removed.
PLAN = {
    JIRA: [(JIRA, 1, None)],
    CONFLUENCE: [(CONFLUENCE, 1, None)],
    PROBE: [(PROBE, 1, 185), (CONFLUENCE, 1516, 1524), (PROBE, 193, 194),
            (CONFLUENCE, 1525, 1535), (PROBE, 204, None)],
}


def compose(lines, spans):
    payload = []
    origins = []
    for path, start, stop in spans:
        offset = None if stop is None else stop - 1
        section = lines[path][start - 1:offset]
        payload.extend(section)
        origins.extend((path, n) for n in range(start, start + len(section)))
    return b''.join(payload), origins


def build(root, output):
    root, output = root.resolve(), output.resolve()
    if output.is_relative_to(root):
        raise ValueError('output must be outside the checkout')
    direct = {path: (root / path).read_bytes() for path in FROZEN}
    for path, payload in direct.items():
        if sha256(payload).hexdigest() != FROZEN[path]:
            raise ValueError(f'{path}: differs from frozen bootstrap source')
    lines = {path: payload.splitlines(keepends=True) for path, payload in direct.items()}
    bundle = {}
    for path, spans in PLAN.items():
        payload, origins = compose(lines, spans)
        if payload != direct[path]:
            raise ValueError(f'{path}: assembly differs from direct source')
        bundle[Path(path).name] = (payload, origins)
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
