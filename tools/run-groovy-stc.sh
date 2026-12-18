#!/usr/bin/env bash
# Groovy static type check gate. Run from the repository root with the CI classpath:
# GROOVY_CP is the pinned Groovy distribution's lib/*.jar without *jaxb*, on the
# pinned JDK (see the CI workflow). The compiled units are the same offline cuts the
# coverage job compiles, endpoint plus test harness, under a global @TypeChecked.
# Each unit is compiled twice, the second time one line lower, because Groovy drops
# errors whose positions collide; tools/groovy-stc-ratchet.py explains and merges.
# Arguments: work directory, baseline file, file to write the current keys to.
set -euo pipefail
work=$1
baseline=$2
current=$3
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"

versions=$(java -cp "$GROOVY_CP" groovy.ui.GroovyMain \
    -e 'print "# groovy=" + GroovySystem.version + "\n# java=" + System.getProperty("java.specification.version")')
printf '%s\n' "$versions" > "$current"
for product in jira confluence; do
    failed=()
    logs=()
    for shift in 0 1; do
        dir="$work/$product/shift$shift"
        mkdir -p "$dir/classes"
        cut="$dir/${product}DCappFootprint.groovy"
        { [[ "$shift" -eq 0 ]] || echo; python3 tools/groovy-coverage.py cut "$product"; } > "$cut"
        java -Xmx2g -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" org.codehaus.groovy.tools.FileSystemCompiler \
            --configscript tools/typechecked-config.groovy -d "$dir/classes" "$cut" > "$dir/stc.log" 2>&1 \
            || failed=(--failed)
        logs+=("$dir/stc.log")
    done
    python3 tools/groovy-stc-ratchet.py extract "$product" "${logs[@]}" "${failed[@]}" >> "$current"
done
python3 tools/groovy-stc-ratchet.py check "$baseline" "$current"
