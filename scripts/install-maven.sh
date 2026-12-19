#!/usr/bin/env bash
# Installs the Maven distribution that .mvn/wrapper/maven-wrapper.properties names in the
# folder mvnw looks in, so that mvnw only has to run it (#188).
#
# mvnw is the script-only wrapper: it downloads that distribution itself, once, with wget or
# curl, and gives up on the first error, a 429 from Maven Central included. Without unzip, as
# in the image's build stage, it fetches the .tar.gz instead, which distributionSha256Sum
# (the .zip's) does not match, and refuses it as "might be compromised". This script fetches
# the .zip with curl, which retries a 429 or a 5xx and waits Maven Central's Retry-After when
# it sends one, checks it against distributionSha256Sum, and unpacks it with the JDK's jar.
# CI and the image's build stage run it before Maven; run it yourself where unzip is missing.
#
#   ./scripts/install-maven.sh
set -euo pipefail

# curl waits 1 s before its first retry and twice as long before each next one, at most
# 10 min, or the server's Retry-After instead; no retry starts after this many seconds. The
# 429s of 2026-12-16 lasted from two to sixteen minutes.
readonly RETRY_MAX_TIME=900

fail() {
  echo "$1" >&2
  exit 1
}

cd "$(dirname "$0")/.."

readonly properties=.mvn/wrapper/maven-wrapper.properties
url="$(sed -n 's/^distributionUrl=//p' "${properties}")"
sum="$(sed -n 's/^distributionSha256Sum=//p' "${properties}")"
[ -n "${url}" ] || fail "${properties} names no distributionUrl."
[ -n "${sum}" ] || fail "${properties} names no distributionSha256Sum."
case "${url}" in
  https://*-bin.zip) ;;
  *) fail "distributionUrl must be an https URL of a -bin.zip: ${url}" ;;
esac

# mvnw's MAVEN_HOME: wrapper/dists/<the file's name without -bin.zip>/<the URL's Java
# String.hashCode, in hex>, computed as mvnw's own hash_string does.
hash_string() {
  local str="$1" h=0 char
  while [ -n "${str}" ]; do
    char="${str%"${str#?}"}"
    h=$(((h * 31 + $(LC_CTYPE=C printf %d "'${char}")) % 4294967296))
    str="${str#?}"
  done
  printf %x "${h}"
}
name="${url##*/}"
main="${name%.zip}"
main="${main%-bin}"
home="${MAVEN_USER_HOME:-${HOME}/.m2}/wrapper/dists/${main}/$(hash_string "${url}")"

if [ ! -d "${home}" ]; then
  tmp="$(mktemp -d)"
  trap 'rm -rf -- "${tmp}"' EXIT
  curl --fail --silent --show-error --retry 20 --retry-connrefused \
    --retry-max-time "${RETRY_MAX_TIME}" --connect-timeout 30 \
    --output "${tmp}/${name}" "${url}"
  echo "${sum}  ${tmp}/${name}" | sha256sum --check --status \
    || fail "${name} does not match distributionSha256Sum; it is not installed."
  (cd "${tmp}" && "${JAVA_HOME:+${JAVA_HOME}/bin/}jar" xf "${name}")
  [ -f "${tmp}/${main}/bin/mvn" ] || fail "${name} holds no ${main}/bin/mvn."
  # jar keeps no file modes, so nothing under bin/ would run.
  chmod +x "${tmp}/${main}"/bin/*
  mkdir -p "${home%/*}"
  # As mvnw does: whoever moves it in first wins, and the other finds it there.
  mv -- "${tmp}/${main}" "${home}" || [ -d "${home}" ] || fail "Cannot move Maven into ${home}."
fi

# mvnw runs an existing MAVEN_HOME without checking it, so prove that it took this one and that
# the Maven in it runs.
output="$(MVNW_VERBOSE=true ./mvnw -B --no-transfer-progress --version)" \
  || fail "mvnw could not run the Maven in ${home}."
grep -Fxq "found existing MAVEN_HOME at ${home}" <<<"${output}" \
  || fail "mvnw did not take ${home}; it may download Maven itself."
grep -q '^Apache Maven ' <<<"${output}" || fail "The Maven in ${home} did not report its version."
echo "Maven is installed in ${home}."
