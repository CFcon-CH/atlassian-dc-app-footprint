#!/usr/bin/env python3
"""Prepare line-preserving Groovy sources and map JaCoCo XML for Sonar."""

from argparse import ArgumentParser
from pathlib import Path
import re
from runpy import run_path
import sys
from xml.etree import ElementTree as ET


def marker(lines, pattern):
    indices = [i for i, line in enumerate(lines) if re.match(pattern, line)]
    if len(indices) != 1:
        raise ValueError(f"expected exactly one source marker: {pattern!r}")
    return indices[0]


PRODUCT_FILES = {
    "jira": (Path("jira/jiraDCappFootprint.groovy"), Path("jira/tests/jiraDCappFootprint.tests.groovy")),
    "confluence": (Path("confluence/confluenceDCappFootprint.groovy"),
                   Path("confluence/tests/confluenceDCappFootprint.tests.groovy")),
}
ASSEMBLY = run_path(str(Path(__file__).with_name('standalone-bootstrap.py')))
PLATFORM_FILES = {product: source for product, (source, _) in PRODUCT_FILES.items()}
PLATFORM_FILES['probe'] = Path('confluence/tools') / ASSEMBLY['PROBE']


def product_source(product, overrides=None):
    return assembled_source(PLATFORM_FILES[product], overrides=overrides)


def assembled_source(source, overrides=None):
    root = Path.cwd()
    paths = ASSEMBLY['load_plan'](root)[source.name]
    payload, origins = ASSEMBLY['compose'](root, paths, overrides=overrides)
    return payload.decode('utf-8').split('\n')[:-1], origins


def shared_paths():
    plan = ASSEMBLY['load_plan'](Path.cwd())
    return sorted({path for source, _ in PRODUCT_FILES.values() for path in plan[source.name]
                   if path.startswith('shared/')})


def cut_lines(product, lines):
    cut = [""] * len(lines)
    if product == "jira":
        ranges = [(marker(lines, r"class Fp \{"), marker(lines, r" \* REST Endpoint\s*$") - 1)]
    else:
        imports = [marker(lines, rf"import java\.util\.regex\.{name}\s*$") for name in ("Matcher", "Pattern")]
        for index in imports:
            cut[index] = lines[index]
        ranges = [
            (marker(lines, r"class Cfp \{"), marker(lines, r"class Analyzer \{")),
            (marker(lines, r"class DecisionRead \{"), marker(lines, r" \* Endpoint\s*$") - 1),
        ]
    for start, stop in ranges:
        if stop <= start:
            raise ValueError("source markers out of order")
        cut[start:stop] = lines[start:stop]
    return cut


def report_rows(root, source):
    files = root.findall(f"./package/sourcefile[@name='{source.name}']")
    if len(files) != 1:
        raise ValueError(f"expected exactly one report entry for {source.name}")
    return files[0].findall('line')


def convert(rows, cut, origins):
    for line in rows:
        number = int(line.attrib["nr"])
        if not (1 <= number <= len(cut)) or not cut[number - 1].strip():
            continue
        yield origins[number - 1], line


def platform_rows(rows, origins):
    """Map rows from a full platform compilation with shared classes kept separate."""
    if not rows:
        raise ValueError('platform report has no executable rows')
    seen = set()
    for row in rows:
        number = int(row.attrib['nr'])
        if number not in range(1, len(origins) + 1):
            raise ValueError(f'platform report line {number} is outside the assembled source')
        if number in seen:
            raise ValueError(f'duplicate platform report line {number}')
        seen.add(number)
        origin = origins[number - 1]
        if origin[0].startswith('shared/'):
            raise ValueError(f'{origin[0]}: publish coverage through the shared class report')
        yield origin, row


def emit_report(mapped_rows):
    files = {}
    for (path, local_line), line in mapped_rows:
        if path not in files:
            files[path] = ET.Element('file', path=path)
        attrs = {"lineNumber": str(local_line), "covered": str(int(line.attrib["ci"]) > 0).lower()}
        missed = int(line.get("mb", "0"))
        covered = int(line.get("cb", "0"))
        if missed + covered:
            attrs.update(branchesToCover=str(missed + covered), coveredBranches=str(covered))
        ET.SubElement(files[path], "lineToCover", attrs)
    for file in files.values():
        ET.indent(file, level=1)
        print('  ' + ET.tostring(file, encoding='unicode'))


def offline_cut(product, lines, origins):
    cut = cut_lines(product, lines)
    for index, (path, _) in enumerate(origins):
        if path.startswith('shared/'):
            if cut[index] != lines[index]:
                raise ValueError(f'{path}: shared source crosses the offline cut boundary for {product}')
            cut[index] = ''  # The exact same class is precompiled once, not omitted.
    return cut


def shared_report(report):
    for source in map(Path, shared_paths()):
        cut = source.read_text(encoding='utf-8').splitlines()
        origins = [(source.as_posix(), n) for n in range(1, len(cut) + 1)]
        emit_report(convert(report_rows(report, source), cut, origins))


def platform_command(command, target):
    source = PLATFORM_FILES[target]
    lines, origins = assembled_source(source)
    if command == 'platform-source':
        for index, (path, _) in enumerate(origins):
            if path.startswith('shared/'):
                lines[index] = ''  # Precompiled once; keep the original line coordinates.
        sys.stdout.write('\n'.join(lines) + '\n')
    else:
        rows = report_rows(ET.parse(sys.stdin), source)
        emit_report(platform_rows(rows, origins))


def main():
    parser = ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    for command in ('cut', 'report', 'original'):
        commands.add_parser(command).add_argument('product', choices=PRODUCT_FILES)
    for command in ('shared', 'report-shared'):
        commands.add_parser(command)
    platform_commands = ('platform-source', 'report-platform')
    for command in platform_commands:
        commands.add_parser(command).add_argument('target', choices=PLATFORM_FILES)
    args = parser.parse_args()
    try:
        if args.command == 'shared':
            sys.stdout.write(''.join(path + '\n' for path in shared_paths()))
            return
        if args.command == 'report-shared':
            shared_report(ET.parse(sys.stdin))
            return
        if args.command in platform_commands:
            platform_command(args.command, args.target)
            return
        source, harness = PRODUCT_FILES[args.product]
        lines, origins = product_source(args.product)
        if args.command == 'original':
            sys.stdout.write('\n'.join(lines) + '\n')
            return
        cut = offline_cut(args.product, lines, origins)
        if args.command == 'cut':
            sys.stdout.write("\n".join(cut) + "\n" + harness.read_text(encoding="utf-8"))
        else:
            emit_report(convert(report_rows(ET.parse(sys.stdin), source), cut, origins))
    except (ValueError, OSError, ET.ParseError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
