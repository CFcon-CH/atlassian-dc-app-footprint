#!/usr/bin/env bash
# Groovy static type check gate. Run from the repository root with the CI classpath:
# GROOVY_CP is the pinned Groovy distribution's lib/*.jar without *jaxb*, on the
# pinned JDK (see the CI workflow). Every unit from tools/groovy-stc-ratchet.py is
# compiled under a global @TypeChecked (tools/typechecked-config.groovy). The probe
# unit must report all of its seeded errors, or the checker cannot be trusted. The
# keys of all other units are checked against tools/groovy-stc-baseline.txt.
# Arguments: work directory, file to write the current keys to.
set -euo pipefail
work=$1
current=$2
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"
ratchet=(python3 tools/groovy-stc-ratchet.py)

java -cp "$GROOVY_CP" groovy.ui.GroovyMain \
    -e 'println "# groovy=" + GroovySystem.version + "\n# java=" + System.getProperty("java.specification.version")' \
    > "$current"
"${ratchet[@]}" units > "$work/units.tsv"
while IFS=$'\t' read -r unit name; do
    dir="$work/$unit"
    mkdir -p "$dir/classes"
    "${ratchet[@]}" source "$unit" > "$dir/$name"
    failed=()
    java -Xmx2g -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" org.codehaus.groovy.tools.FileSystemCompiler \
        --configscript tools/typechecked-config.groovy -d "$dir/classes" "$dir/$name" > "$dir/stc.log" 2>&1 \
        || failed=(--failed)
    if [[ "$unit" == probe ]]; then
        "${ratchet[@]}" probe-check "${failed[@]}" < "$dir/stc.log"
    else
        "${ratchet[@]}" keys "$unit" "${failed[@]}" < "$dir/stc.log" >> "$current"
    fi
done < "$work/units.tsv"
"${ratchet[@]}" check < "$current"
