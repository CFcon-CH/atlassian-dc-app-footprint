#!/usr/bin/env bash
# Exercise the same instrumented extractor used to build the report.
set -euo pipefail
work=$1
shift
"$@" tests/executable-lines/input.groovy.fixture > "$work/extractor-fixture.txt"
# Field initializers, same-line statements, catch/throw, closures and class bodies.
diff -u <(printf '%s\n' 6 10 11 12 18 19 23 27 28 29 36) "$work/extractor-fixture.txt"
if "$@" > "$work/extractor-usage.log" 2>&1; then
    printf 'Extractor unexpectedly accepted no input file\n' >&2
    exit 1
fi
grep -Fq 'IllegalArgumentException: usage: executable-lines.groovy <file.groovy>' "$work/extractor-usage.log"