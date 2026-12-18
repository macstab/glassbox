#!/bin/sh
# Writes the released version into the setup snippets of the user-facing docs and the example builds,
# so they name the release that ships them (RELEASE.md). Run by semantic-release's prepare step with the
# next version; the files are committed with the release commit. POSIX sh and sed -E only.
set -eu

VERSION=${1:?usage: pin-docs-version.sh VERSION}
cd "$(dirname "$0")/../.."

for FILE in README.md docs/design/maven-classpath.md \
  $(find examples -name pom.xml -o -name build.gradle.kts | sort); do
  TMP=$(mktemp)
  # Gradle plugin and dependency coordinates, the <version> of every GlassBox Maven artifact (a literal
  # one; ${glassbox.version} stays), then the glassbox.version property of the Maven examples.
  sed -E \
    -e "s/(id\(\"com\.macstab\.glassbox\"\) version \")[^\"]*\"/\1$VERSION\"/" \
    -e "s/(com\.macstab\.glassbox:glassbox-[a-z-]+:)[0-9][^\"]*\"/\1$VERSION\"/" \
    -e "/<groupId>com\.macstab\.glassbox<\/groupId>/,/<\/(dependency|plugin)>/ s/<version>[0-9][^<]*</<version>$VERSION</" \
    -e "s/<glassbox\.version>[^<]*</<glassbox.version>$VERSION</" \
    "$FILE" >"$TMP"
  cat "$TMP" >"$FILE"
  rm -f "$TMP"
done
