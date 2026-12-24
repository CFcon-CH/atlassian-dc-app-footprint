#!/usr/bin/env bash
# Compile the complete registry probe once and run its platform tests on every profile in
# tools/platform-jars.txt. Called by run-groovy-coverage.sh with GROOVY_CP set.
# Arguments: work directory, compiled shared classes, JaCoCo runtime agent.
# Leaves WORK/classes and WORK/platform.exec for the caller's reports.
set -euo pipefail
work=$1
shared=$2
agent=$3
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"

mkdir -p "$work/fixtures" "$work/classes"
declare -A jars=()
while read -r profile digest url; do
    [[ $profile == '#'* ]] && continue
    jar="$work/$profile/${url##*/}"
    mkdir -p "$work/$profile"
    curl -fsS --proto '=https' --retry 3 --max-time 60 -o "$jar" "$url"
    printf '%s  %s\n' "$digest" "$jar" | sha256sum --check --strict --quiet
    jars[$profile]="${jars[$profile]:-}$jar:"
done < tools/platform-jars.txt

compiler=(java -Xmx2g -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" org.codehaus.groovy.tools.FileSystemCompiler --indy)
"${compiler[@]}" -d "$work/fixtures" tests/platform/CustomEndpointDelegate.groovy
source="$work/scriptRunnerRegistryProbe.groovy"
python3 tools/groovy-coverage.py platform-source probe > "$source"
# One set of classes for every profile, as the raw probes of both runs are united.
"${compiler[@]}" --classpath "$work/fixtures:$shared:${jars[confluence-9.2]}$GROOVY_CP" -d "$work/classes" "$source"

rm -f "$work/platform.exec"
for profile in "${!jars[@]}"; do
    java -Xmx2g -Dfile.encoding=UTF-8 \
        "-javaagent:$agent=destfile=$work/platform.exec,append=true,includes=RegistryProbe*:scriptRunnerRegistryProbe*:SalCallback*" \
        -cp "$work/classes:$work/fixtures:$shared:${jars[$profile]}$GROOVY_CP" \
        groovy.ui.GroovyMain tests/platform/registry-probe.tests.groovy "$profile"
done
