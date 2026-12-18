#!/usr/bin/env python3
"""Ratchet for Groovy static type check (STC) errors, with a scope guard.

A unit is one compiled source. For Jira and Confluence it is the line-preserving
offline cut from groovy-coverage.py, endpoint plus test harness, so the test
doubles are checked too. The Groovy tools are units of their own. Every unit is
compiled with tools/typechecked-config.groovy, a global @TypeChecked whose
checker reports every error position (see that file for the Groovy 3 bug it
fixes). The probe unit proves on the CI toolchain that colliding positions are
all reported.

An error is keyed by the original file and its message, with paths, line and
column removed, so an edit above an old error does not turn it into a new one.
Errors are compared as multisets of keys, never as counts: one fixed error and
one new error with a different message must not cancel out.

Code outside the units, the live endpoint blocks for example, needs the Jira,
Confluence and ScriptRunner APIs and cannot be compiled here. The scope guard
fails on any changed Groovy line outside the units, so such a change is never
silently green.

Every command reads standard input and takes no file argument:
  units                  unit name and source file name, one unit per line
  source UNIT            the unit's source
  keys UNIT [--failed]   compiler log of the unit in, error keys out
  probe-check [--failed] compiler log of the probe unit in; fails unless every
                         seeded error was reported
  check                  current keys in; fails on keys the baseline
                         tools/groovy-stc-baseline.txt does not cover
  shrink                 current keys in; drops fixed keys from the baseline,
                         which never grows
  scope                  'git diff -U0' in; fails on changed Groovy lines outside
                         the units
"""

from argparse import ArgumentParser
from collections import Counter
from pathlib import Path
from runpy import run_path
import sys

# The first file of a product unit is cut; every other file is compiled whole.
PRODUCT_UNITS = {
    "jira": (Path("jira/jiraDCappFootprint.groovy"), Path("jira/tests/jiraDCappFootprint.tests.groovy")),
    "confluence": (Path("confluence/confluenceDCappFootprint.groovy"),
                   Path("confluence/tests/confluenceDCappFootprint.tests.groovy")),
}
TOOL_UNITS = {
    "parsecheck": (Path("tools/parsecheck.groovy"),),
    "typechecked-config": (Path("tools/typechecked-config.groovy"),),
}
UNITS = {**PRODUCT_UNITS, **TOOL_UNITS}
PROBE = "probe"
# Positions whose stock Groovy 3 keys collide: (3, 47) and (5, 47) both give
# 1 << 63, (8, 45) and (16, 44) both give 0. Stock @TypeChecked reports two errors.
PROBE_POSITIONS = ((3, 47), (5, 47), (8, 45), (16, 44))
BASELINE = Path("tools/groovy-stc-baseline.txt")
SETTINGS = ("groovy", "java")


class RatchetError(Exception):
    pass


def cut_lines(product, lines):
    # The coverage job's own cut, so both gates compile the same code.
    coverage = run_path(str(Path(__file__).with_name("groovy-coverage.py")))
    try:
        return coverage["cut_lines"](product, lines)
    except ValueError as error:
        raise RatchetError(f"{product}: {error}") from error


def unit_files(unit):
    """Return (file, lines compiled) for each file of a unit, in source order."""
    files = []
    for index, path in enumerate(UNITS[unit]):
        lines = path.read_text(encoding="utf-8").splitlines()
        files.append((path, cut_lines(unit, lines) if unit in PRODUCT_UNITS and index == 0 else lines))
    return files


def probe_source():
    lines = [""] * max(line for line, _ in PROBE_POSITIONS)
    lines[0] = "Object o = new Object()"
    for line, column in PROBE_POSITIONS:
        declaration = f"def v{line} = "
        # The error is reported at the receiver o of the missing property.
        lines[line - 1] = " " * (column - 1 - len(declaration)) + f"{declaration}o.p{line}"
    return lines


def source(unit):
    if unit == PROBE:
        return "\n".join(probe_source()) + "\n"
    return "".join("\n".join(lines) + "\n" for _, lines in unit_files(unit))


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


def extract(unit, log, failed):
    """Return the (line, column, message) errors of one compiler log."""
    lines = log.splitlines()
    errors, reported = [], []
    for index, line in enumerate(lines):
        at, count = position(line), reported_count(line)
        if at and index:
            # The header before it reads '<path>: <line>: <message>'.
            marker = f": {at[0]}: "
            header = lines[index - 1]
            if marker in header:
                errors.append((at[0], at[1], " ".join(header.split(marker, 1)[1].split())))
        elif count is not None:
            reported.append(count)
    if failed and not reported:
        raise RatchetError(f"{unit}: the compiler failed without an error report")
    if reported and reported != [len(errors)]:
        raise RatchetError(f"{unit}: the compiler reported {reported[0]} errors, {len(errors)} were read")
    if not failed and errors:
        raise RatchetError(f"{unit}: errors were read from a compilation that succeeded")
    return errors


def keys(unit, log, failed):
    """Return the sorted keys of a unit's compiler log, mapped to the original files."""
    ends, end = [], 0
    for path, lines in unit_files(unit):
        end += len(lines)
        ends.append((end, path.as_posix()))
    found = []
    for line, _, message in extract(unit, log, failed):
        owner = next((path for last, path in ends if line <= last), None)
        if owner is None:
            raise RatchetError(f"{unit}: error at line {line} is past the end of the unit")
        found.append(f"{owner}\t{message}")
    return sorted(found)


def probe_check(log, failed):
    reported = sorted((line, column) for line, column, _ in extract(PROBE, log, failed))
    if reported != sorted(PROBE_POSITIONS):
        raise RatchetError(f"{PROBE}: the type checker reported {reported}, expected {sorted(PROBE_POSITIONS)}; "
                           "it drops errors, so the gate cannot be trusted")
    return f"{PROBE}: all {len(reported)} seeded errors at colliding positions were reported\n"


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
        path, message = key.split("\t", 1)
        out.write(f"::error file={path}::New static type check error (x{count}): {message}\n")
    for key, count in sorted(fixed.items()):
        path, message = key.split("\t", 1)
        out.write(f"::notice file={path}::Fixed static type check error (x{count}), "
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


def checked_lines():
    """Return the type-checked line numbers of each file in a unit.

    A blank line is neutral wherever it is: it cannot add a type error.
    """
    checked = {}
    for unit in UNITS:
        for path, compiled in unit_files(unit):
            original = path.read_text(encoding="utf-8").splitlines()
            checked[path.as_posix()] = {number for number, (line, kept) in enumerate(zip(original, compiled), 1)
                                        if kept.strip() or not line.strip()}
    return checked


def changed_lines(diff):
    """Return {path: changed line numbers} of the new side of a 'git diff -U0'.

    A pure deletion touches the lines on both sides of the gap.
    """
    changed, path = {}, None
    for line in diff.splitlines():
        if line.startswith("+++ "):
            name = line[4:]
            path = name[2:] if name.startswith("b/") else None
        elif line.startswith("@@ ") and path and path.endswith(".groovy"):
            start, _, count = line.split()[2].lstrip("+").partition(",")
            start, count = int(start), int(count or 1)
            lines = range(start, start + count) if count else (start, start + 1)
            changed.setdefault(path, set()).update(number for number in lines if number > 0)
    return changed


def scope(diff, out):
    checked, outside, total = checked_lines(), 0, 0
    for path, lines in sorted(changed_lines(diff).items()):
        total += len(lines)
        missing = sorted(lines - checked.get(path, set()))
        outside += len(missing)
        # Report contiguous runs, not every line.
        runs = []
        for number in missing:
            if runs and runs[-1][1] == number - 1:
                runs[-1][1] = number
            else:
                runs.append([number, number])
        for first, last in runs:
            out.write(f"::error file={path},line={first},endLine={last}::Groovy change outside the static "
                      "type check scope; it cannot be type-checked in CI (see CONTRIBUTING.md)\n")
    out.write(f"Groovy scope: {total} changed line(s), {outside} outside the type-checked units\n")
    return 1 if outside else 0


def main():
    parser = ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("units")
    commands.add_parser("source").add_argument("unit", choices=[*UNITS, PROBE])
    keys_parser = commands.add_parser("keys")
    keys_parser.add_argument("unit", choices=UNITS)
    probe_parser = commands.add_parser("probe-check")
    for command in (keys_parser, probe_parser):
        command.add_argument("--failed", action="store_true", help="the compiler exited with a non-zero status")
    for name in ("check", "shrink", "scope"):
        commands.add_parser(name)
    args = parser.parse_args()
    try:
        stdin = "" if args.command in ("units", "source") else sys.stdin.read()
        if args.command == "units":
            sys.stdout.write("".join(f"{unit}\t{files[0].name}\n" for unit, files in UNITS.items()))
            sys.stdout.write(f"{PROBE}\tProbe.groovy\n")
        elif args.command == "source":
            sys.stdout.write(source(args.unit))
        elif args.command == "keys":
            sys.stdout.write("".join(key + "\n" for key in keys(args.unit, stdin, args.failed)))
        elif args.command == "probe-check":
            sys.stdout.write(probe_check(stdin, args.failed))
        elif args.command == "check":
            return check(stdin, sys.stdout)
        elif args.command == "scope":
            return scope(stdin, sys.stdout)
        else:
            print(f"dropped {shrink(stdin)} fixed error(s) from {BASELINE.as_posix()}")
        return 0
    except (RatchetError, OSError, UnicodeDecodeError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    sys.exit(main())
