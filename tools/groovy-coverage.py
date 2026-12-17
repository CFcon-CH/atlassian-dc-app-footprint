#!/usr/bin/env python3
"""Make a line-preserving offline Groovy cut or convert its JaCoCo XML for Sonar."""

from argparse import ArgumentParser
from pathlib import Path
import re
from xml.etree import ElementTree as ET


def marker(lines, pattern):
    indices = [i for i, line in enumerate(lines) if re.match(pattern, line)]
    if len(indices) != 1:
        raise ValueError(f"expected exactly one source marker: {pattern!r}")
    return indices[0]


def make_cut(product, source, harness, target):
    lines = source.read_text(encoding="utf-8").splitlines()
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
    target.write_text("\n".join(cut) + "\n" + harness.read_text(encoding="utf-8"),
                      encoding="utf-8", newline="\n")


def convert(output, documents):
    coverage = ET.Element("coverage", version="1")
    for path, cut, report in zip(documents[::3], documents[1::3], documents[2::3], strict=True):
        source = Path(path)
        cut_lines = Path(cut).read_text(encoding="utf-8").splitlines()
        source_count = len(source.read_text(encoding="utf-8").splitlines())
        files = ET.parse(report).findall(f"./package/sourcefile[@name='{source.name}']")
        if len(files) != 1:
            raise ValueError(f"expected exactly one report entry for {source.name}")
        file = ET.SubElement(coverage, "file", path=source.as_posix())
        for line in files[0].findall("line"):
            number = int(line.attrib["nr"])
            if not (1 <= number <= source_count) or not cut_lines[number - 1].strip():
                continue
            attrs = {"lineNumber": str(number), "covered": str(int(line.attrib["ci"]) > 0).lower()}
            missed = int(line.get("mb", "0"))
            covered = int(line.get("cb", "0"))
            if missed + covered:
                attrs.update(branchesToCover=str(missed + covered), coveredBranches=str(covered))
            ET.SubElement(file, "lineToCover", attrs)
    ET.indent(coverage)
    ET.ElementTree(coverage).write(output, encoding="utf-8", xml_declaration=True)


def main():
    parser = ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    cut = commands.add_parser("cut")
    cut.add_argument("product", choices=("jira", "confluence"))
    for name in ("source", "harness", "target"):
        cut.add_argument(name, type=Path)
    report = commands.add_parser("report")
    report.add_argument("output", type=Path)
    report.add_argument("documents", nargs="+", metavar="SOURCE CUT JACOCO_XML")
    args = parser.parse_args()
    try:
        if args.command == "cut":
            make_cut(args.product, args.source, args.harness, args.target)
        else:
            convert(args.output, args.documents)
    except (ValueError, OSError, ET.ParseError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
