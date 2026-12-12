#!/usr/bin/env bash
# Downloads the newest early-access JDK (default: Temurin) through the foojay Disco API and prints
# its JAVA_HOME. Builds are cached, so repeated calls are cheap.
#
#   export GLASSBOX_JDK_EA="$(scripts/fetch-ea-jdk.sh)"
#
# Environment: GLASSBOX_EA_DISTRIBUTION (default temurin), GLASSBOX_JDK_CACHE (default
# ~/.cache/glassbox/jdk).
set -euo pipefail

distribution="${GLASSBOX_EA_DISTRIBUTION:-temurin}"
cache="${GLASSBOX_JDK_CACHE:-$HOME/.cache/glassbox/jdk}"
api="https://api.foojay.io/disco/v3.0"

case "$(uname -s)" in
  Darwin) os=macos ;;
  Linux) os=linux ;;
  MINGW* | MSYS* | CYGWIN*) os=windows ;;
  *) echo "Unsupported OS $(uname -s)" >&2; exit 1 ;;
esac
case "$(uname -m)" in
  arm64 | aarch64) arch=aarch64 ;;
  x86_64 | amd64) arch=x64 ;;
  *) echo "Unsupported architecture $(uname -m)" >&2; exit 1 ;;
esac
archive=tar.gz
[ "$os" = windows ] && archive=zip

major=$(curl -fsSL "$api/major_versions?ea=true&ga=true&maintained=true" \
  | python3 -c 'import json,sys; print(max(v["major_version"] for v in json.load(sys.stdin)["result"] if v["release_status"] == "ea"))')

package=$(curl -fsSL "$api/packages?version=${major}-ea&distribution=${distribution}&operating_system=${os}&architecture=${arch}&archive_type=${archive}&package_type=jdk&release_status=ea&latest=available" \
  | python3 -c 'import json,sys; p=json.load(sys.stdin)["result"][0]; print(p["java_version"] + " " + p["links"]["pkg_download_redirect"])')
version="${package%% *}"
url="${package#* }"

target="$cache/$distribution-$version-$os-$arch"
if [ ! -d "$target" ]; then
  mkdir -p "$target.tmp"
  if [ "$archive" = zip ]; then
    curl -fsSL "$url" -o "$target.tmp/jdk.zip"
    # python3 is needed above anyway; unzip is not on every runner image.
    (cd "$target.tmp" && python3 -m zipfile -e jdk.zip . && rm jdk.zip)
  else
    curl -fsSL "$url" | tar -xz -C "$target.tmp"
  fi
  mv "$target.tmp" "$target"
fi

home=$(find "$target" -maxdepth 5 -type f -path '*/bin/javac*' | head -1)
home="$(dirname "$(dirname "$home")")"
if [ "$os" = windows ] && command -v cygpath > /dev/null; then
  home="$(cygpath -m "$home")"
fi
echo "$home"
