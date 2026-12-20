#!/usr/bin/env bash
# Parse all three deployment entry points from the repository root.
set -euo pipefail
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"

for script in jira/jiraDCappFootprint.groovy confluence/confluenceDCappFootprint.groovy \
              confluence/tools/scriptRunnerRegistryProbe.groovy; do
    java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" groovy.ui.GroovyMain tools/parsecheck.groovy "$script"
done
