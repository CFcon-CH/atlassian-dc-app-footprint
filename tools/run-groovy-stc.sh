#!/usr/bin/env bash
# Groovy static type check gate. Run from the repository root with the CI classpath:
# GROOVY_CP is the pinned Groovy distribution's lib/*.jar without *jaxb*, on the
# pinned JDK (see the CI workflow). The compiled units are the same offline cuts the
# coverage job compiles, endpoint plus test harness, under a global @TypeChecked.
# Each unit is compiled twice, the second time one line lower, because Groovy drops
# errors whose positions collide; tools/groovy-stc-ratchet.py explains and merges.
# The result is checked against tools/groovy-stc-baseline.txt.
# Arguments: work directory, file to write the current keys to.
set -euo pipefail
work=$1
current=$2
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"

java -cp "$GROOVY_CP" groovy.ui.GroovyMain \
    -e 'println "# groovy=" + GroovySystem.version + "\n# java=" + System.getProperty("java.specification.version")' \
    > "$current"
for product in jira confluence; do
    records="$work/$product/errors.tsv"
    mkdir -p "$work/$product"
    : > "$records"
    for shift in 0 1; do
        dir="$work/$product/shift$shift"
        mkdir -p "$dir/classes"
        cut="$dir/${product}DCappFootprint.groovy"
        { [[ "$shift" -eq 0 ]] || echo; python3 tools/groovy-coverage.py cut "$product"; } > "$cut"
        failed=()
        java -Xmx2g -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" org.codehaus.groovy.tools.FileSystemCompiler \
            --configscript tools/typechecked-config.groovy -d "$dir/classes" "$cut" > "$dir/stc.log" 2>&1 \
            || failed=(--failed)
        python3 tools/groovy-stc-ratchet.py extract "$product" "$shift" "${failed[@]}" \
            < "$dir/stc.log" >> "$records"
    done
    python3 tools/groovy-stc-ratchet.py keys "$product" < "$records" >> "$current"
done
python3 tools/groovy-stc-ratchet.py check < "$current"
