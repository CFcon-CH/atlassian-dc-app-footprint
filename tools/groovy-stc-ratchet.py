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

  extract PRODUCT LOG... [--failed]  print the keys; LOG number i (from 0) is
                                     the compilation shifted by i blank lines
  check BASELINE CURRENT             fail on keys not covered by the baseline
  shrink BASELINE CURRENT            drop fixed keys; the baseline never grows
"""

from argparse import ArgumentParser
from collections import Counter
from pathlib import Path
import re
import sys

PRODUCT_FILES = {
    "jira": (Path("jira/jiraDCappFootprint.groovy"), Path("jira/tests/jiraDCappFootprint.tests.groovy")),
    "confluence": (Path("confluence/confluenceDCappFootprint.groovy"),
                   Path("confluence/tests/confluenceDCappFootprint.tests.groovy")),
}
HEADER = re.compile(r"^\S.*?: (\d+): (.+)\n @ line \d+, column (\d+)\.$", re.MULTILINE)
TRAILER = re.compile(r"^(\d+) errors?$", re.MULTILINE)
SETTING = re.compile(r"^# (groovy|java)=(\S+)$")


class RatchetError(Exception):
    pass


def read_log(product, shift, log, failed):
    """Return the set of (line, column, message) of one log, in unshifted lines."""
    errors = {(int(line) - shift, int(column), " ".join(message.split()))
              for line, message, column in HEADER.findall(log)}
    reported = [int(count) for count in TRAILER.findall(log)]
    if failed and not reported:
        raise RatchetError(f"{product}: the compiler failed without an error report")
    if reported and reported != [len(errors)]:
        raise RatchetError(f"{product}: the compiler reported {reported[0]} errors, {len(errors)} were read")
    if not failed and errors:
        raise RatchetError(f"{product}: errors were read from a compilation that succeeded")
    return errors


def extract(product, logs, failed):
    """Return the sorted keys of the merged FileSystemCompiler logs of the product's cut."""
    endpoint, harness = PRODUCT_FILES[product]
    # The cut has one line per endpoint line, so a higher line is in the harness.
    endpoint_lines = len(endpoint.read_text(encoding="utf-8").splitlines())
    errors = set()
    for shift, log in enumerate(logs):
        errors |= read_log(product, shift, log, failed)
    return sorted(f"{(endpoint if line <= endpoint_lines else harness).as_posix()}\t{message}"
                  for line, _, message in errors)


def read_keys(path):
    """Return the settings and the key multiset of a baseline or current file."""
    settings, keys = {}, Counter()
    for line in path.read_text(encoding="utf-8").splitlines():
        setting = SETTING.match(line)
        if setting:
            settings[setting.group(1)] = setting.group(2)
        elif line and not line.startswith("#"):
            keys[line] += 1
    return settings, keys


def check(baseline_path, current_path, out):
    baseline_settings, baseline = read_keys(baseline_path)
    current_settings, current = read_keys(current_path)
    for name in ("groovy", "java"):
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


def shrink(baseline_path, current_path):
    """Rewrite the baseline as its intersection with the current keys."""
    text = baseline_path.read_text(encoding="utf-8").splitlines()
    _, baseline = read_keys(baseline_path)
    _, current = read_keys(current_path)
    kept = baseline & current
    lines = [line for line in text if line.startswith("#")] + sorted(kept.elements())
    baseline_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return sum(baseline.values()) - sum(kept.values())


def main():
    parser = ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    extract_parser = commands.add_parser("extract")
    extract_parser.add_argument("product", choices=PRODUCT_FILES)
    extract_parser.add_argument("logs", type=Path, nargs="+")
    extract_parser.add_argument("--failed", action="store_true",
                                help="the compiler exited with a non-zero status")
    for name in ("check", "shrink"):
        sub = commands.add_parser(name)
        sub.add_argument("baseline", type=Path)
        sub.add_argument("current", type=Path)
    args = parser.parse_args()
    try:
        if args.command == "extract":
            logs = [log.read_text(encoding="utf-8") for log in args.logs]
            sys.stdout.write("".join(key + "\n" for key in extract(args.product, logs, args.failed)))
            return 0
        if args.command == "check":
            return check(args.baseline, args.current, sys.stdout)
        print(f"dropped {shrink(args.baseline, args.current)} fixed error(s) from {args.baseline}")
        return 0
    except (RatchetError, OSError, UnicodeDecodeError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    sys.exit(main())
