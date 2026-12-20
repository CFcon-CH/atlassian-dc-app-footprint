#!/usr/bin/env bash
# Run from the repository root: assemble the approved tag into a new scratch bundle.
set -euo pipefail
scratch=${1:?Pass an existing scratch directory outside the checkout}
tag=${2:?Pass the release tag}
[[ $tag =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
commit=$(git rev-parse HEAD)
[[ $commit == "$(git rev-parse "refs/tags/$tag^{commit}")" ]]
git merge-base --is-ancestor "$commit" refs/remotes/origin/main

version() {
    local values
    values=$(sed -nE 's/^[[:space:]]*static final String VERSION = "([0-9]+\.[0-9]+)"$/\1/p' "$1")
    [[ $values =~ ^[0-9]+\.[0-9]+$ ]] || return 1
    printf '%s' "$values"
}

jira=jiraDCappFootprint.groovy
confluence=confluenceDCappFootprint.groovy
probe=scriptRunnerRegistryProbe.groovy
# Independently compare checkout assembly with the tagged canonical tree.
mkdir "$scratch/tagged"
git -c core.autocrlf=false -c core.eol=lf archive "$commit" | tar -xf - -C "$scratch/tagged"
python3 tools/standalone-bootstrap.py . "$scratch/assembled"
python3 "$scratch/tagged/tools/standalone-bootstrap.py" "$scratch/tagged" "$scratch/repeat"
diff -r "$scratch/assembled" "$scratch/repeat"
jira_version=$(version "$scratch/assembled/$jira")
confluence_version=$(version "$scratch/assembled/$confluence")
probe_version=$(version "$scratch/assembled/$probe")
git show "$commit:README.md" > "$scratch/README.committed.md"
python3 "$scratch/tagged/tools/readme-version-lockstep.py" "$scratch/tagged/README.md" "$jira_version" "$confluence_version"
diff -u "$scratch/README.committed.md" "$scratch/tagged/README.md"
git diff --exit-code "$commit" -- README.md
output="$scratch/bundle"
mkdir "$output"
for name in "$jira" "$confluence" "$probe"; do
    cp "$scratch/assembled/$name" "$output/"
done
printf 'bundle=%s\ncommit=%s\n%s=%s\n%s=%s\n%s=%s\n' "$tag" "$commit" \
    "${jira##*/}" "$jira_version" "${confluence##*/}" "$confluence_version" \
    "${probe##*/}" "$probe_version" > "$output/SOURCES.txt"
(cd "$output" && LC_ALL=C sha256sum -- *.groovy SOURCES.txt > SHA256SUMS)
