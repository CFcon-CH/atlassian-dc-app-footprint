#!/usr/bin/env bash
# Run from the repository root with the CI Groovy/JDK classpath.
# Arguments: work directory, JaCoCo runtime agent, JaCoCo CLI, Sonar report path.
set -euo pipefail
work=$1
agent=$2
cli=$3
output=$4
: "${GROOVY_CP:?Set GROOVY_CP to the Groovy distribution classpath}"

mkdir -p "$work/shared-classes"
coverage=(python3 tools/groovy-coverage.py)
compiler=(java -Xmx2g -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" org.codehaus.groovy.tools.FileSystemCompiler --indy)
extractor=tools/executable-lines.groovy
mkdir -p "$work/extractor-classes"
"${compiler[@]}" -d "$work/extractor-classes" "$extractor"
# Union probes from the extractor's tests and every real extraction.
rm -f "$work/extractor.exec"
executable_lines=(java -Xmx2g -Dfile.encoding=UTF-8 "-javaagent:$agent=destfile=$work/extractor.exec,append=true"
                  -cp "$work/extractor-classes:$GROOVY_CP" executable-lines)
bash tests/executable-lines/run.sh "$work" "${executable_lines[@]}"
"${coverage[@]}" shared > "$work/shared-sources.txt"
mapfile -t shared < "$work/shared-sources.txt"
if ((${#shared[@]})); then
    "${compiler[@]}" -d "$work/shared-classes" "${shared[@]}"
fi
classpath="$work/shared-classes:$GROOVY_CP"
for product in jira confluence; do
    dir="$work/$product"
    harness_class="${product}DCappFootprint"
    mkdir -p "$dir/classes" "$dir/original"
    cut="$dir/$harness_class.groovy"
    original="$dir/original/$harness_class.groovy"
    "${coverage[@]}" original "$product" > "$original"
    "${executable_lines[@]}" "$original" > "$dir/executable-lines.txt"
    "${coverage[@]}" cut "$product" > "$cut"
    "${compiler[@]}" --classpath "$classpath" -d "$dir/classes" "$cut"
    while IFS= read -r -d '' class; do
        if [[ -e $dir/classes/${class#"$work/shared-classes/"} ]]; then
            printf 'Product %s shadows a shared class: %s\n' "$product" "$class" >&2
            exit 1
        fi
    done < <(find "$work/shared-classes" -type f -name '*.class' -print0)
    # The script body and its closures are the appended test harness, not endpoint
    # code. Its large run() also exceeds the JVM method limit after instrumentation.
    java -Xmx2g -Dfile.encoding=UTF-8 "-Dfootprint.source=$original" \
        "-javaagent:$agent=destfile=$dir/offline.exec,append=false,excludes=$harness_class:$harness_class\$*" \
        -cp "$dir/classes:$classpath" "$harness_class" 2> "$dir/stderr.log" || {
            cat "$dir/stderr.log" >&2
            exit 1
        }
    cat "$dir/stderr.log" >&2
    if grep -q 'Error while instrumenting' "$dir/stderr.log"; then
        exit 1
    fi
    java -jar "$cli" report "$dir/offline.exec" --classfiles "$dir/classes" \
        --sourcefiles "$dir" --xml "$dir/jacoco.xml"
    "${coverage[@]}" report "$product" --executable-lines "$dir/executable-lines.txt" \
        < "$dir/jacoco.xml" > "$dir/sonar.xml"
done
# The registry probe has no offline cut: it runs whole, on the platform interfaces.
probe="$work/probe"
bash tools/run-probe-coverage.sh "$probe" "$work/shared-classes" "$agent"
java -jar "$cli" report "$probe/platform.exec" --classfiles "$probe/classes" --xml "$probe/jacoco.xml"
"${coverage[@]}" report-platform probe < "$probe/jacoco.xml" > "$probe/sonar.xml"
# All suites load one immutable compilation of the shared classes. Union the
# raw probes, not the per-source branch counts from several XML files.
if ((${#shared[@]})); then
    java -jar "$cli" merge "$work/jira/offline.exec" "$work/confluence/offline.exec" "$probe/platform.exec" \
        --destfile "$work/shared.exec"
    java -jar "$cli" report "$work/shared.exec" --classfiles "$work/shared-classes" --xml "$work/shared.xml"
    "${coverage[@]}" report-shared < "$work/shared.xml" > "$work/shared-sonar.xml"
else
    : > "$work/shared-sonar.xml"
fi
"${coverage[@]}" unloaded "$extractor" confluence/tools/scriptRunnerRegistryProbe.groovy > "$work/unloaded-sources"
while IFS= read -r -d '' source; do
    "${executable_lines[@]}" "./$source" | "${coverage[@]}" report-unloaded -- "$source"
done < "$work/unloaded-sources" > "$work/unloaded-sonar.xml"
java -jar "$cli" report "$work/extractor.exec" --classfiles "$work/extractor-classes" --xml "$work/extractor.xml"
"${coverage[@]}" report-compiled "$extractor" < "$work/extractor.xml" > "$work/extractor-sonar.xml"
{
    printf '<coverage version="1">\n'
    cat "$work/jira/sonar.xml" "$work/confluence/sonar.xml" "$work/shared-sonar.xml" "$probe/sonar.xml" \
        "$work/extractor-sonar.xml" "$work/unloaded-sonar.xml"
    printf '</coverage>\n'
} > "$output"
