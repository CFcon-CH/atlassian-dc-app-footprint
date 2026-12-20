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

jira=jira/jiraDCappFootprint.groovy
confluence=confluence/confluenceDCappFootprint.groovy
probe=confluence/tools/scriptRunnerRegistryProbe.groovy
jira_version=$(version "$jira")
confluence_version=$(version "$confluence")
probe_version=$(version "$probe")
python3 tools/readme-version-lockstep.py README.md "$jira_version" "$confluence_version"
git diff --exit-code -- README.md
python3 tools/standalone-bootstrap.py . "$scratch/assembled"
python3 tools/standalone-bootstrap.py . "$scratch/repeat"
diff -r "$scratch/assembled" "$scratch/repeat"
output="$scratch/bundle"
mkdir "$output"
for path in "$jira" "$confluence" "$probe"; do
    asset="$scratch/assembled/${path##*/}"
    git show "$commit:$path" | cmp - "$asset"
    cp "$asset" "$output/"
done
printf 'bundle=%s\ncommit=%s\n%s=%s\n%s=%s\n%s=%s\n' "$tag" "$commit" \
    "${jira##*/}" "$jira_version" "${confluence##*/}" "$confluence_version" \
    "${probe##*/}" "$probe_version" > "$output/SOURCES.txt"
(cd "$output" && LC_ALL=C sha256sum -- *.groovy SOURCES.txt > SHA256SUMS)
