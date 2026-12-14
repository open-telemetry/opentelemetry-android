#!/bin/bash -e

if [[ -n "${PREVIOUS_RELEASE_TAG:-}" ]]; then
  prior_version=${PREVIOUS_RELEASE_TAG#v}
  if [[ "$PREVIOUS_RELEASE_TAG" != v* ]] ||
     ! "$(dirname "$0")/parse-version.sh" "$prior_version" > /dev/null; then
    echo "The previous release tag must be a v-prefixed release version" >&2
    exit 1
  fi
  if [[ "$prior_version" == "$1" ]]; then
    echo "The previous release tag must differ from v$1" >&2
    exit 1
  fi
  tag_ref="refs/tags/$PREVIOUS_RELEASE_TAG"
  if ! git rev-parse --verify --quiet "$tag_ref^{commit}" > /dev/null; then
    echo "Previous release tag $PREVIOUS_RELEASE_TAG was not found" >&2
    exit 1
  fi
  if git merge-base --is-ancestor HEAD "$tag_ref"; then
    echo "Previous release tag $PREVIOUS_RELEASE_TAG leaves no commits to release" >&2
    exit 1
  fi
  echo "$prior_version"
  exit
fi

from_version_json=$("$(dirname "$0")/parse-version.sh" "$1")
major=$(echo "$from_version_json" | jq -r '.major')
minor=$(echo "$from_version_json" | jq -r '.minor')
patch=$(echo "$from_version_json" | jq -r '.patch')
rc=$(echo "$from_version_json" | jq -r '.rc')

if [ "$rc" ] && [ "$rc" -gt 1 ]; then
  prior_version="$major.$minor.$patch-rc.$((rc - 1))"
else
  if [ "$patch" -eq 0 ]; then
    if [ "$minor" -eq 0 ]; then
      prior_major=$((major - 1))
      prior_version=$(grep -m 1 -Eo "^## Version $prior_major\.[0-9]+\.[0-9]+ " CHANGELOG.md | grep -Eo "[0-9]+\.[0-9]+\.[0-9]+" )
    else
      prior_version="$major.$((minor - 1)).0"
    fi
  else
    prior_version="$major.$minor.$((patch - 1))"
  fi
fi

echo "$prior_version"
