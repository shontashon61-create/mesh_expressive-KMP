#!/usr/bin/env bash
# Called only by the explicit release steps, never ordinary QA builds.
set -euo pipefail
tag=${1:?missing release tag}
shift
[[ "$tag" != -* && "$#" -gt 0 ]] && git check-ref-format "refs/tags/$tag" || exit 1
for asset in "$@"; do
  [[ -s "$asset" ]] || { echo "Missing or empty asset: $asset" >&2; exit 1; }
done

if [[ "${CREATE_RELEASE:-true}" == true ]] && ! gh release view "$tag" >/dev/null 2>&1; then
  # The Windows and iOS jobs run independently. Either one can finish first.
  if gh release create "$tag" "$@" --target "${GITHUB_SHA:?}" --title "$tag" --generate-notes; then
    exit 0
  fi
  # The other job may have created the release between view and create.
  for pause in 1 2 4; do
    if gh release view "$tag" >/dev/null 2>&1; then break; fi
    sleep "$pause"
  done
fi
gh release upload "$tag" "$@" --clobber
