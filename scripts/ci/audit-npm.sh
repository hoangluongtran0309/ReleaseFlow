#!/usr/bin/env bash
# Fails on any high or critical advisory in one npm package directory's dependencies, except
# those listed below for that directory. An exception is an advisory no release fixes yet,
# with the reason it cannot reach what ReleaseFlow ships. A fix that no release of the packages
# bringing the dependency in accepts counts as none, so long as an override to it has been tried
# and fails. Once npm stops reporting one for its directory, this fails too, so the exception is
# removed rather than left to hide a later advisory of the same ID.
#
#   ./scripts/ci/audit-npm.sh .          the application's own: the CSS build
#   ./scripts/ci/audit-npm.sh website    the documentation site's
set -euo pipefail

# Each exception is the directory it applies to, as the repository names it, and the advisory.
# An entry reads ". GHSA-xxxx-xxxx-xxxx", with its reason in a comment above it.
readonly ALLOWED=(
  # GHSA-42h4-gpjh-8xhf, excessive CPU in removeSubsets() on many deeply nested or wide nodes,
  # and GHSA-67qx-9g9r-35qr, nested feed items multiplying media objects in getFeed(): domutils
  # up to 4.0.2, fixed in 4.1.0. Both are denial of service on untrusted HTML or feeds. The site
  # gets domutils 2.8.0 and 3.2.2 through cheerio 1.2.0, cheerio 1.0.0-rc.12 (the search plugin),
  # and renderkid 3.0.0, and no release of cheerio, cheerio-select, or renderkid takes domutils 4.
  # An override to 4.1.2 breaks the build (css-select 4 and 5 call it as their adapter:
  # "adapter.isTag is not a function"). It runs only while the site builds, on the site's own
  # pages, and never reaches the JAR, the image, or the static site; remove both entries when a
  # parent release takes domutils 4.1.
  "website GHSA-42h4-gpjh-8xhf"
  "website GHSA-67qx-9g9r-35qr"
  # GHSA-8hjf-fpv2-qp3w, quadratic time on crafted HTML, and GHSA-fqqw-8w82-9whr, escaped template
  # delimiters that minification decodes: every html-minifier-terser up to 8.0.0, the latest, and
  # no release fixes them. The site gets 7.2.0 through @docusaurus/bundler 3.10.2 and 6.1.0 through
  # html-webpack-plugin 5.6.8. It runs only while the site builds, on the site's own reviewed pages,
  # so nobody else's HTML can slow it down, and no template engine reads the pages it writes: GitHub
  # Pages serves them as they are. It never reaches the JAR or the image; remove both entries when a
  # release of html-minifier-terser fixes them and both parents take it, or an override to it works.
  "website GHSA-8hjf-fpv2-qp3w"
  "website GHSA-fqqw-8w82-9whr"
)

[ "$#" -eq 1 ] || { echo "usage: $0 <package directory>, such as . or website" >&2; exit 2; }
root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${root}/$1"
[ -f package.json ] || { echo "$1 has no package.json" >&2; exit 2; }
# The directory as the list names it: "." for the repository root, "website" for the site.
directory="$(realpath --relative-to="${root}" .)"

# npm audit exits non-zero whenever it finds anything; the JSON says what.
report="$(npm audit --json || true)"
found="$(printf '%s' "${report}" | node -e '
  let input = "";
  process.stdin.on("data", (chunk) => (input += chunk)).on("end", () => {
    const audit = JSON.parse(input);
    if (audit.error) {
      console.error(audit.error.summary);
      process.exit(2);
    }
    const advisories = new Set();
    for (const vulnerability of Object.values(audit.vulnerabilities ?? {})) {
      for (const via of vulnerability.via) {
        if (typeof via === "object" && ["high", "critical"].includes(via.severity)) {
          advisories.add([via.url.split("/").pop(), via.name, via.severity].join(" "));
        }
      }
    }
    console.log([...advisories].sort().join("\n"));
  });
')"

# The advisories this directory may report. Compared in the shell: piping the list into
# grep -q could cut printf off mid-write, which pipefail would read as "not listed".
allowed=()
for entry in "${ALLOWED[@]}"; do
  [ "${entry%% *}" = "${directory}" ] && allowed+=("${entry#* }")
done

listed() {
  local id
  for id in "${allowed[@]}"; do
    [ "${id}" = "$1" ] && return 0
  done
  return 1
}

failed=0
while read -r id package severity; do
  [ -n "${id}" ] || continue
  if listed "${id}"; then
    echo "ok - ${id} (${package}, ${severity}) in ${directory} is a listed exception."
  else
    echo "not ok - ${id} (${package}, ${severity}) in ${directory}; update the dependency, or list it with its reason."
    failed=1
  fi
done <<< "${found}"

for id in "${allowed[@]}"; do
  if ! grep -q "^${id} " <<< "${found}"; then
    echo "not ok - ${id} is no longer reported in ${directory}; remove its exception."
    failed=1
  fi
done

exit "${failed}"
