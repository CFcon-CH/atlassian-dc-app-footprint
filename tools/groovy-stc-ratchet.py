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
reports every changed Groovy line outside the units and every Groovy file that
was deleted, renamed or copied outside them or changed as binary, so such a
change is never silently green. A diff it cannot fully read aborts it.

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
  scope                  'git diff -U0' in; fails on Groovy changes outside the
                         units (run in the checkout of the diff's new side)
"""

from argparse import ArgumentParser
from collections import Counter
from pathlib import Path
import re
from runpy import run_path
import subprocess
import sys

# The first file of a product unit is cut; every other file is compiled whole.
PRODUCT_UNITS = {
    "jira": (Path("jira/jiraDCappFootprint.groovy"), Path("jira/tests/jiraDCappFootprint.tests.groovy")),
    "confluence": (Path("confluence/confluenceDCappFootprint.groovy"),
                   Path("confluence/tests/confluenceDCappFootprint.tests.groovy")),
}
TOOL_UNITS = {
    "executable-lines": (Path("tools/executable-lines.groovy"),),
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


COVERAGE_TOOL = Path(__file__).with_name('groovy-coverage.py')


def product_cut(product, overrides=None, *, standalone=None):
    # Same canonical inputs and boundary as coverage, with shared units in place
    # so the existing typecheck compiles both product contexts.
    coverage = run_path(str(COVERAGE_TOOL))
    try:
        if standalone is not None:
            return standalone, coverage['cut_lines'](product, standalone), []
        lines, origins = coverage['product_source'](product, overrides)
        return lines, coverage['cut_lines'](product, lines), origins
    except ValueError as error:
        raise RatchetError(f"{product}: {error}") from error


def unit_source(unit):
    """Return the compiler input and one diagnostic owner per line."""
    paths = UNITS[unit]
    lines, owners = [], []
    if unit in PRODUCT_UNITS:
        endpoint, *paths = paths
        _, cut, origins = product_cut(unit)
        lines.extend(cut)
        # Keep pre-cutover diagnostic keys for product-specific code; shared
        # source starts with no allowance from either product baseline.
        owners.extend(path if path.startswith('shared/') else endpoint.as_posix() for path, _ in origins)
    for path in paths:
        part = path.read_text(encoding='utf-8').splitlines()
        lines.extend(part)
        owners.extend([path.as_posix()] * len(part))
    return lines, owners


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
    lines, _ = unit_source(unit)
    return '\n'.join(lines) + '\n'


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
    _, owners = unit_source(unit)
    found = []
    for line, _, message in extract(unit, log, failed):
        if not 0 < line <= len(owners):
            raise RatchetError(f"{unit}: error at line {line} is past the end of the unit")
        found.append(f"{owners[line - 1]}\t{message}")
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


def file_states(original, compiled):
    return [bool(kept.strip()) if line.strip() else None for line, kept in zip(original, compiled)]


def product_line_states(overrides=None):
    states = {}
    for unit in PRODUCT_UNITS:
        original, compiled, origins = product_cut(unit, overrides)
        for (path, number), state in zip(origins, file_states(original, compiled), strict=True):
            rows = states.setdefault(path, [])
            if number > len(rows):
                rows.append(state)
            elif state is False:
                rows[number - 1] = False
    return states


def line_states():
    """Return, for each file of a unit, whether each of its lines is type-checked.

    A blank line is None: it is neutral wherever it is, as it cannot add a type error.
    """
    states = product_line_states()
    for path in [paths[-1] for paths in UNITS.values()]:
        lines = path.read_text(encoding='utf-8').splitlines()
        states[path.as_posix()] = file_states(lines, lines)
    return states


def line_outside(states, number):
    """Whether a changed line is outside the units; states is None for a file of no unit."""
    return not states or not 0 < number <= len(states) or states[number - 1] is False


def removed_outside(change, product_paths, checked):
    """Classify deletions against the preimage, not the neighbors of the new gap."""
    if change.kind == "copied" or not change.removed:
        return []
    if change.old not in product_paths:
        return [] if change.old in checked else sorted(change.removed)
    # The ordinary Git diff's index line names a blob in this checkout's object
    # store. This also works with CI's shallow checkout and needs no second tree.
    if not change.old_blob:
        raise RatchetError(f"diff: missing old blob ID for {change.old}")
    blob = subprocess.run(["git", "cat-file", "blob", change.old_blob], capture_output=True, check=False)
    if blob.returncode:
        raise RatchetError(f"diff: cannot read old blob {change.old_blob} for {change.old}")
    lines = blob.stdout.decode("utf-8").splitlines()
    if max(change.removed) > len(lines) or min(change.removed) < 1:
        raise RatchetError(f"diff: removed lines out of range for {change.old}")
    # A former standalone at the retained endpoint path has its own complete
    # cut. Splicing it into the new recipe would duplicate the cut's markers.
    legacy = {
        PRODUCT_UNITS['jira'][0].as_posix(): ('jira', 'class Fp {'),
        PRODUCT_UNITS['confluence'][0].as_posix(): ('confluence', 'class Cfp {'),
    }
    if change.old in legacy and legacy[change.old][1] in lines:
        original, compiled, _ = product_cut(legacy[change.old][0], standalone=lines)
        states = file_states(original, compiled)
    else:
        states = product_line_states({change.old: blob.stdout})[change.old]
    return sorted(number for number in change.removed if line_outside(states, number))


# Git's C-quoting of a path: these escapes, three-digit octal bytes, plain characters.
QUOTE_ESCAPES = {"a": 7, "b": 8, "t": 9, "n": 10, "v": 11, "f": 12, "r": 13, '"': 34, "\\": 92}
HUNK = re.compile(r"@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")
INDEX = re.compile(r"index ([0-9a-f]{4,64})\.\.[0-9a-f]{4,64}(?: [0-7]{6})?")
# Extended header lines that name no path and change no Groovy line.
NEUTRAL_HEADERS = ("old mode ", "new mode ", "new file mode ",
                   "similarity index ", "dissimilarity index ")
OUTSIDE = "outside the static type check scope; it cannot be type-checked in CI (see CONTRIBUTING.md)"


def unquote(name):
    """Return a path as Git wrote it in a diff, with its C-quoting undone."""
    if not name.startswith('"'):
        return name
    if len(name) < 2 or not name.endswith('"'):
        raise RatchetError(f"diff: unterminated quoted path {name}")
    text, raw, index = name[1:-1], bytearray(), 0
    while index < len(text):
        char, code, octal = text[index], text[index + 1:index + 2], text[index + 1:index + 4]
        if char != "\\":
            raw += char.encode("utf-8")
            index += 1
        elif code in QUOTE_ESCAPES:
            raw.append(QUOTE_ESCAPES[code])
            index += 2
        elif len(octal) == 3 and all(digit in "01234567" for digit in octal):
            raw.append(int(octal, 8))
            index += 4
        else:
            raise RatchetError(f"diff: unknown escape in the quoted path {name}")
    # A path that is not UTF-8 cannot name a unit, so it is reported, not refused.
    return raw.decode("utf-8", errors="replace")


def side(name, prefix):
    """Return the path of one side of a '---' or '+++' line, or None for /dev/null."""
    # Git ends a path that contains a space with a tab there.
    name = name.removesuffix("\t")
    if name == "/dev/null":
        return None
    path = unquote(name)
    if not path.startswith(prefix):
        raise RatchetError(f"diff: expected a path starting with {prefix}, got {name}")
    return path[len(prefix):]


def same_sides(names):
    """Return the path of a 'diff --git' line whose two sides name one file, else None.

    Both sides are then quoted alike and differ only in their prefix, so they split
    in the middle, which is unambiguous even for a path with spaces.
    """
    half = len(names) // 2
    old, gap, new = names[:half], names[half:half + 1], names[half + 1:]
    if gap != " " or len(old) != len(new):
        return None
    old, new = unquote(old), unquote(new)
    return old[2:] if old.startswith("a/") and new.startswith("b/") and old[2:] == new[2:] else None


class FileChange:
    """One file of a diff: its paths (None for a side that does not exist), its kind,
    and its removed and added line numbers in their respective versions."""

    def __init__(self, names):
        self.old = self.new = same_sides(names)
        self.kind, self.removed, self.added, self.in_headers = "changed", set(), set(), True
        self.old_blob = None

    def header(self, line):
        """Apply one extended header line."""
        for word, kind in (("rename", "renamed"), ("copy", "copied")):
            if line.startswith(f"{word} from "):
                self.old, self.kind = unquote(line[len(word) + 6:]), kind
                return
            if line.startswith(f"{word} to "):
                self.new = unquote(line[len(word) + 4:])
                return
        if line.startswith("--- "):
            self.old = side(line[4:], "a/")
        elif line.startswith("+++ "):
            self.new = side(line[4:], "b/")
        elif line.startswith("deleted file mode "):
            self.new = None
        elif line.startswith("Binary files ") and line.endswith(" differ"):
            self.kind = "binary"
        elif index := INDEX.fullmatch(line):
            self.old_blob = index[1]
        elif not line.startswith(NEUTRAL_HEADERS):
            raise RatchetError(f"diff: unexpected line {line!r}")

    def finding(self, checked):
        """Return (path, what) if the whole file is a finding, else None."""
        if self.new is None:
            return self.old, "deleted"
        if self.kind == "binary":
            return self.new, "changed as binary"
        if self.kind != "changed" and self.new not in checked:
            return self.new, f"{self.kind} from {self.old}"
        return None


def body_line(left, line):
    """Consume a line of the current hunk's body, left = [removed, added] lines to come.

    Return False if no body line is due. A body is taken by its counts, so a changed
    line that reads like a header is never taken for one.
    """
    removed, added = left
    if removed and line.startswith("-"):
        left[0] -= 1
    elif added and not removed and line.startswith("+"):
        left[1] -= 1
    elif removed or added:
        if not line.startswith("\\ "):  # '\ No newline at end of file'
            raise RatchetError(f"diff: a hunk ends early at {line!r}")
    else:
        return False
    return True


def file_line(changes, left, line):
    """Read a line between hunk bodies: a file's start, header or hunk header."""
    change = changes[-1] if changes else None
    hunk = HUNK.match(line)
    if line.startswith("diff --git "):
        changes.append(FileChange(line[11:]))
    elif change is None:
        raise RatchetError(f"diff: expected 'diff --git', got {line!r}")
    elif hunk:
        change.in_headers = False
        left[:] = [int(hunk[2] or 1), int(hunk[4] or 1)]
        for numbers, start, count in ((change.removed, int(hunk[1]), left[0]),
                                      (change.added, int(hunk[3]), left[1])):
            numbers.update(range(start, start + count))
    elif line.startswith("\\ ") and not change.in_headers:
        return
    elif change.in_headers and not line.startswith("@@"):
        change.header(line)
    else:
        raise RatchetError(f"diff: unexpected line {line!r}")


def parse_diff(diff):
    """Return the FileChange of every file in a 'git diff -U0'; anything unexpected aborts."""
    changes, left = [], [0, 0]
    # Git ends every line with a newline; a changed line may hold any other line break.
    for line in diff.removesuffix("\n").split("\n") if diff else ():
        if not body_line(left, line):
            file_line(changes, left, line)
    if any(left):
        raise RatchetError("diff: the last hunk is incomplete")
    if any(change.old is None and change.new is None for change in changes):
        raise RatchetError("diff: a file change names no path")
    return changes


def escape(value, is_property=False):
    """Escape a workflow command's message, or one of its properties."""
    value = value.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    return value.replace(":", "%3A").replace(",", "%2C") if is_property else value


def runs(numbers):
    """Return the contiguous [first, last] runs of sorted line numbers."""
    found = []
    for number in numbers:
        if found and found[-1][1] == number - 1:
            found[-1][1] = number
        else:
            found.append([number, number])
    return found


def scope(diff, out):
    units, outside, total, files = line_states(), 0, 0, 0
    product_paths = units.keys() - {paths[-1].as_posix() for paths in UNITS.values()}
    changes = [change for change in parse_diff(diff)
               if any(path and path.endswith(".groovy") for path in (change.old, change.new))]
    for change in sorted(changes, key=lambda change: (change.new or change.old, change.old or "")):
        finding = change.finding(units)
        if finding:
            path, what = finding
            files += 1
            out.write(f"::error file={escape(path, True)}::{escape(f'Groovy file {what} {OUTSIDE}')}\n")
        if change.new is None:
            continue
        states, path = units.get(change.new), escape(change.new, True)
        lines = sorted(number for number in change.added if line_outside(states, number))
        removed = removed_outside(change, product_paths, units)
        total += len(change.added) + (len(change.removed) if change.kind != "copied" else 0)
        outside += len(lines) + len(removed)
        for first, last in runs(lines):
            out.write(f"::error file={path},line={first},endLine={last}::{escape(f'Groovy change {OUTSIDE}')}\n")
        for first, last in runs(removed):
            location = f"old line {first}" if first == last else f"old lines {first}–{last}"
            old_path = escape(change.old, True)
            out.write(f"::error file={old_path}::{escape(f'Groovy deletion ({location}) {OUTSIDE}')}\n")
    out.write(f"Groovy scope: {total} changed line(s) or deletion(s), {outside} outside the type-checked units; "
              f"{files} file(s) deleted, moved or binary outside them\n")
    return 1 if outside or files else 0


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
        # Bytes, so no line break is translated. A changed line in a diff need not be
        # UTF-8; its paths are, or C-quoted.
        errors = "replace" if args.command == "scope" else "strict"
        stdin = "" if args.command in ("units", "source") else sys.stdin.buffer.read().decode("utf-8", errors)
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
