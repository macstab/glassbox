#!/bin/sh
# Adds the docs version pin to the release image's .releaserc (semantic-release.yml): an exec step
# that runs pin-docs-version.sh before the release commit, and the pinned files as assets of that
# commit. Everything else in the image's configuration stays as it is. POSIX sh and jq.
set -eu

CONFIG=${1:-.releaserc}
jq '
  def name: if type == "array" then .[0] else . end;
  .plugins as $plugins
  | .plugins = ([$plugins[] | select(name != "@semantic-release/git")]
      + [["@semantic-release/exec", {prepareCmd: ".github/scripts/pin-docs-version.sh ${nextRelease.version}"}]]
      + [$plugins[] | select(name == "@semantic-release/git")
          | .[1].assets += ["README.md", "docs/design/maven-classpath.md",
            "examples/**/pom.xml", "examples/**/build.gradle.kts"]])
' "$CONFIG" >"$CONFIG.tmp"
mv "$CONFIG.tmp" "$CONFIG"
