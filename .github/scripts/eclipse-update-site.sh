#!/usr/bin/env bash
# Adds a release's Eclipse update site to the GitHub Pages checkout and rewrites the p2 composite
# repository over all versions (publish-release.yml). Usage: eclipse-update-site.sh ZIP VERSION SITE_DIR
#
# SITE_DIR/updates/VERSION/ holds the update site of that release; SITE_DIR/updates/ is a composite
# repository whose children are every version directory, so https://macstab.github.io/glassbox/updates/
# stays the one URL users and the Eclipse Marketplace point at.
set -euo pipefail

zip=$1
version=$2
updates=$3/updates

rm -rf "${updates:?}/$version"
mkdir -p "$updates/$version"
unzip -q "$zip" -d "$updates/$version"
for required in artifacts.jar content.jar; do
  [ -f "$updates/$version/$required" ] || { echo "$zip has no $required" >&2; exit 1; }
done

children=$(find "$updates" -mindepth 1 -maxdepth 1 -type d -name '[0-9]*' -exec basename {} \; | sort -V)
count=$(printf '%s\n' "$children" | grep -c .)
timestamp=$(date +%s)000

composite() { # file, processing instruction, repository type
  {
    echo "<?xml version='1.0' encoding='UTF-8'?>"
    echo "<?$2 version='1.0.0'?>"
    echo "<repository name='GlassBox' type='$3' version='1.0.0'>"
    echo "  <properties size='2'>"
    echo "    <property name='p2.timestamp' value='$timestamp'/>"
    echo "    <property name='p2.atomic.composite.loading' value='true'/>"
    echo "  </properties>"
    echo "  <children size='$count'>"
    printf '%s\n' "$children" | while read -r child; do echo "    <child location='$child'/>"; done
    echo "  </children>"
    echo "</repository>"
  } > "$updates/$1"
}
composite compositeContent.xml compositeMetadataRepository \
  org.eclipse.equinox.internal.p2.metadata.repository.CompositeMetadataRepository
composite compositeArtifacts.xml compositeArtifactRepository \
  org.eclipse.equinox.internal.p2.artifact.repository.CompositeArtifactRepository
printf '%s\n' 'version=1' \
  'metadata.repository.factory.order=compositeContent.xml,\!' \
  'artifact.repository.factory.order=compositeArtifacts.xml,\!' > "$updates/p2.index"

echo "Update site $version added; composite children: $(printf '%s ' $children)"
