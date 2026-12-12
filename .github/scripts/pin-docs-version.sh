#!/bin/sh
# Writes the released version into the setup snippets of the user-facing docs, so they name the
# release that ships them (RELEASE.md). Run by semantic-release's prepare step with the next
# version; the files are committed with the release commit. POSIX sh and sed -E only.
set -eu

VERSION=${1:?usage: pin-docs-version.sh VERSION}
cd "$(dirname "$0")/../.."

for FILE in README.md docs/design/maven-classpath.md; do
  TMP=$(mktemp)
  # Gradle plugin and dependency coordinates, then the <version> of every GlassBox Maven artifact.
  sed -E \
    -e "s/(id\(\"com\.macstab\.glassbox\"\) version \")[^\"]*\"/\1$VERSION\"/" \
    -e "s/(com\.macstab\.glassbox:glassbox-[a-z-]+:)[0-9][^\"]*\"/\1$VERSION\"/" \
    -e "/<groupId>com\.macstab\.glassbox<\/groupId>/,/<\/(dependency|plugin)>/ s/<version>[^<]*</<version>$VERSION</" \
    "$FILE" >"$TMP"
  cat "$TMP" >"$FILE"
  rm -f "$TMP"
done
