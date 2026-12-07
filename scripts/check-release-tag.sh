#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C

fail() {
    printf '%s\n' "$*" >&2
    exit 1
}

number='(0|[1-9][0-9]*)'
pre_id='(0|[1-9][0-9]*|[0-9A-Za-z-]*[A-Za-z-][0-9A-Za-z-]*)'
build_id='[0-9A-Za-z-]+'
semver="^v${number}\.${number}\.${number}(-${pre_id}(\.${pre_id})*)?(\+${build_id}(\.${build_id})*)?$"

tag=${1:?Expected a version tag}
[[ $tag =~ $semver ]] || fail "Invalid release tag: $tag"
commit=$(git rev-parse --verify "refs/tags/$tag^{commit}")
[[ $commit == "$(git rev-parse HEAD)" ]] || fail 'The checkout does not match the release tag.'
git merge-base --is-ancestor "$commit" refs/remotes/origin/main ||
    fail 'The release tag must point to a commit reachable from origin/main.'

version_name() {
    sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)"[[:space:]]*$/\1/p'
}

version_code() {
    sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([1-9][0-9]*)[[:space:]]*$/\1/p'
}

current_gradle=$(git show "$commit:app/build.gradle.kts")
name=$(version_name <<< "$current_gradle")
code=$(version_code <<< "$current_gradle")
[[ $name == "${tag#v}" ]] || fail "versionName must match ${tag#v}."
[[ $code =~ ^[1-9][0-9]{0,9}$ ]] && (( code <= 2100000000 )) ||
    fail 'versionCode must be a decimal integer from 1 to 2100000000.'

while IFS= read -r prior; do
    [[ $prior != "$tag" && $prior =~ $semver ]] || continue
    prior_code=$(git show "refs/tags/$prior:app/build.gradle.kts" | version_code)
    [[ $prior_code =~ ^[1-9][0-9]{0,9}$ ]] ||
        fail "Cannot read versionCode for $prior."
    (( code > prior_code )) || fail "versionCode must be greater than $prior ($prior_code)."
done < <(git tag --merged refs/remotes/origin/main --list 'v*')

prerelease=false
if [[ ${tag%%+*} == *-* ]]; then
    prerelease=true
fi
printf 'commit=%s\nversion_name=%s\nversion_code=%s\nprerelease=%s\n' "$commit" "$name" "$code" "$prerelease"
