#!/usr/bin/env python3
"""Ratchet for Groovy static type check (STC) errors in the offline CI units.

The CI unit of a product is the line-preserving cut from groovy-coverage.py: the
endpoint keeps its own line numbers and the test harness follows it. The unit is
compiled with tools/typechecked-config.groovy, so @TypeChecked covers all of it.

Groovy 3 reports at most one STC error per key (long) line << 16 + column. Java
reads that as line << (16 + column) with the shift taken mod 64, so different
positions collide and the later error is silently dropped. The runner therefore
compiles each unit a second time, shifted down by one blank line, which moves the
collisions; the errors of both passes are merged by position.

An error is keyed by the original file and its message, with paths, line and
column removed, so an edit above an old error does not turn it into a new one.
Errors are compared as multisets of keys, never as counts: one fixed error and
one new error with a different message must not cancel out.

Every command reads standard input and takes no file argument:
  extract PRODUCT SHIFT [--failed]  compiler log of a cut shifted by SHIFT lines
                                    in, positioned errors out
  keys PRODUCT                      positioned errors of all passes in, keys out
  check                             current keys in; fails on keys the baseline
                                    tools/groovy-stc-baseline.txt does not cover
  shrink                            current keys in; drops fixed keys from the
                                    baseline, which never grows
"""

from argparse import ArgumentParser
from collections import Counter
from pathlib import Path
import sys

PRODUCT_FILES = {
    "jira": (Path("jira/jiraDCappFootprint.groovy"), Path("jira/tests/jiraDCappFootprint.tests.groovy")),
    "confluence": (Path("confluence/confluenceDCappFootprint.groovy"),
                   Path("confluence/tests/confluenceDCappFootprint.tests.groovy")),
}
BASELINE = Path("tools/groovy-stc-baseline.txt")
SETTINGS = ("groovy", "java")


class RatchetError(Exception):
    pass


def position(line):
    """Return (line, column) of a ' @ line L, column C.' line, or None."""
    words = line.split()
    if line.startswith(" @ line ") and len(words) == 5 and words[3] == "column":
        number, column = words[2].rstrip(","), words[4].rstrip(".")
        if number.isdigit() and column.isdigit():
            return int(number), int(column)
    return None


def reported_count(line):
    """Return N of the trailing 'N error' or 'N errors' line, or None."""
    words = line.split()
    if len(words) == 2 and words[0].isdigit() and words[1] in ("error", "errors"):
        return int(words[0])
    return None


def extract(product, shift, log, failed):
    """Return the (line, column, message) errors of one log, in unshifted lines."""
    lines = log.splitlines()
    errors, reported = set(), []
    for index, line in enumerate(lines):
        at, count = position(line), reported_count(line)
        if at and index:
            # The header before it reads '<path>: <line>: <message>'.
            marker = f": {at[0]}: "
            header = lines[index - 1]
            if marker in header:
                message = " ".join(header.split(marker, 1)[1].split())
                errors.add((at[0] - shift, at[1], message))
        elif count is not None:
            reported.append(count)
    if failed and not reported:
        raise RatchetError(f"{product}: the compiler failed without an error report")
    if reported and reported != [len(errors)]:
        raise RatchetError(f"{product}: the compiler reported {reported[0]} errors, {len(errors)} were read")
    if not failed and errors:
        raise RatchetError(f"{product}: errors were read from a compilation that succeeded")
    return sorted(errors)


def keys(product, records):
    """Merge positioned errors of all passes and return the sorted keys."""
    endpoint, harness = PRODUCT_FILES[product]
    # The cut has one line per endpoint line, so a higher line is in the harness.
    endpoint_lines = len(endpoint.read_text(encoding="utf-8").splitlines())
    errors = {tuple(record.split("\t", 2)) for record in records.splitlines() if record}
    return sorted(f"{(endpoint if int(line) <= endpoint_lines else harness).as_posix()}\t{message}"
                  for line, _, message in errors)


def parse_keys(text):
    """Return the settings and the key multiset of a baseline or a current key list."""
    settings, found = {}, Counter()
    for line in text.splitlines():
        name, _, value = line[2:].partition("=")
        if line.startswith("# ") and name in SETTINGS and value:
            settings[name] = value
        elif line and not line.startswith("#"):
            found[line] += 1
    return settings, found


def check(current_text, out):
    baseline_settings, baseline = parse_keys(BASELINE.read_text(encoding="utf-8"))
    current_settings, current = parse_keys(current_text)
    for name in SETTINGS:
        if baseline_settings.get(name) != current_settings.get(name):
            raise RatchetError(f"{name} {current_settings.get(name)} does not match the baseline's "
                               f"{baseline_settings.get(name)}; the baseline is only valid for its toolchain")
    new, fixed = current - baseline, baseline - current
    for key, count in sorted(new.items()):
        source, message = key.split("\t", 1)
        out.write(f"::error file={source}::New static type check error (x{count}): {message}\n")
    for key, count in sorted(fixed.items()):
        source, message = key.split("\t", 1)
        out.write(f"::notice file={source}::Fixed static type check error (x{count}), "
                  f"run 'shrink' to drop it from the baseline: {message}\n")
    out.write(f"STC errors: {sum(current.values())} now, {sum(baseline.values())} in the baseline, "
              f"{sum(new.values())} new, {sum(fixed.values())} fixed\n")
    return 1 if new else 0


def shrink(current_text):
    """Rewrite the baseline as its intersection with the current keys."""
    text = BASELINE.read_text(encoding="utf-8")
    _, baseline = parse_keys(text)
    _, current = parse_keys(current_text)
    kept = baseline & current
    lines = [line for line in text.splitlines() if line.startswith("#")] + sorted(kept.elements())
    BASELINE.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return sum(baseline.values()) - sum(kept.values())


def main():
    parser = ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    extract_parser = commands.add_parser("extract")
    extract_parser.add_argument("product", choices=PRODUCT_FILES)
    extract_parser.add_argument("shift", type=int, choices=(0, 1))
    extract_parser.add_argument("--failed", action="store_true",
                                help="the compiler exited with a non-zero status")
    commands.add_parser("keys").add_argument("product", choices=PRODUCT_FILES)
    commands.add_parser("check")
    commands.add_parser("shrink")
    args = parser.parse_args()
    try:
        stdin = sys.stdin.read()
        if args.command == "extract":
            errors = extract(args.product, args.shift, stdin, args.failed)
            sys.stdout.write("".join(f"{line}\t{column}\t{message}\n" for line, column, message in errors))
        elif args.command == "keys":
            sys.stdout.write("".join(key + "\n" for key in keys(args.product, stdin)))
        elif args.command == "check":
            return check(stdin, sys.stdout)
        else:
            print(f"dropped {shrink(stdin)} fixed error(s) from {BASELINE.as_posix()}")
        return 0
    except (RatchetError, OSError, UnicodeDecodeError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    sys.exit(main())
