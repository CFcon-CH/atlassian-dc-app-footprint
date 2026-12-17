#!/usr/bin/env python3
"""Make a line-preserving offline Groovy cut or convert its JaCoCo XML for Sonar."""

from argparse import ArgumentParser
from pathlib import Path
import re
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


def convert(source, cut, report):
    files = ET.parse(report).findall(f"./package/sourcefile[@name='{source.name}']")
    if len(files) != 1:
        raise ValueError(f"expected exactly one report entry for {source.name}")
    file = ET.Element("file", path=source.as_posix())
    for line in files[0].findall("line"):
        number = int(line.attrib["nr"])
        if not (1 <= number <= len(cut)) or not cut[number - 1].strip():
            continue
        attrs = {"lineNumber": str(number), "covered": str(int(line.attrib["ci"]) > 0).lower()}
        missed = int(line.get("mb", "0"))
        covered = int(line.get("cb", "0"))
        if missed + covered:
            attrs.update(branchesToCover=str(missed + covered), coveredBranches=str(covered))
        ET.SubElement(file, "lineToCover", attrs)
    ET.indent(file, level=1)
    return "  " + ET.tostring(file, encoding="unicode")


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("cut", "report"))
    parser.add_argument("product", choices=PRODUCT_FILES)
    args = parser.parse_args()
    try:
        source, harness = PRODUCT_FILES[args.product]
        cut = cut_lines(args.product, source.read_text(encoding="utf-8").splitlines())
        if args.command == "cut":
            sys.stdout.write("\n".join(cut) + "\n" + harness.read_text(encoding="utf-8"))
        else:
            print(convert(source, cut, sys.stdin))
    except (ValueError, OSError, ET.ParseError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
