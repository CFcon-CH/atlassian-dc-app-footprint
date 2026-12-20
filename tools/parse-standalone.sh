#!/usr/bin/env bash
# Parse all three deployment entry points from the repository root.
set -euo pipefail
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"

scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
python3 tools/standalone-bootstrap.py . "$scratch/assembled"
for script in "$scratch/assembled/"*.groovy; do
    java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" groovy.ui.GroovyMain tools/parsecheck.groovy "$script"
done
