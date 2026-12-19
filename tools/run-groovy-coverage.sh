#!/usr/bin/env bash
# Run from the repository root with the CI Groovy/JDK classpath.
# Arguments: work directory, JaCoCo runtime agent, JaCoCo CLI, Sonar report path.
set -euo pipefail
work=$1
agent=$2
cli=$3
output=$4
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"

for product in jira confluence; do
    source="$product/${product}DCappFootprint.groovy"
    dir="$work/$product"
    mkdir -p "$dir/classes"
    cut="$dir/${source##*/}"
    python3 tools/groovy-coverage.py cut "$product" > "$cut"
    java -Xmx2g -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" \
        org.codehaus.groovy.tools.FileSystemCompiler --indy -d "$dir/classes" "$cut"
    # The script body and its closures are the appended test harness, not endpoint
    # code. Its large run() also exceeds the JVM method limit after instrumentation.
    harness_class="${product}DCappFootprint"
    java -Xmx2g -Dfile.encoding=UTF-8 \
        "-javaagent:$agent=destfile=$dir/offline.exec,append=false,excludes=$harness_class:$harness_class\$*" \
        -cp "$dir/classes:$GROOVY_CP" "$harness_class" 2> "$dir/stderr.log" || {
            cat "$dir/stderr.log" >&2
            exit 1
        }
    cat "$dir/stderr.log" >&2
    if grep -q 'Error while instrumenting' "$dir/stderr.log"; then
        exit 1
    fi
    java -jar "$cli" report "$dir/offline.exec" --classfiles "$dir/classes" \
        --sourcefiles "$dir" --xml "$dir/jacoco.xml"
    python3 tools/groovy-coverage.py report "$product" < "$dir/jacoco.xml" > "$dir/sonar.xml"
done
{
    printf '<coverage version="1">\n'
    cat "$work/jira/sonar.xml" "$work/confluence/sonar.xml"
    printf '</coverage>\n'
} > "$output"
