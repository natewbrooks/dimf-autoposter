#!/usr/bin/env bash
# Rebuilds `docs/dimf-autoposter.jar`, the browser demo. Needs a JDK 11+ and curl.
set -euo pipefail
cd "$(dirname "$0")/.."

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir "$work/classes"

maven=https://repo1.maven.org/maven2
curl -fsSL -o "$work/json.jar" "$maven/org/json/json/20240303/json-20240303.jar"
curl -fsSL -o "$work/datepicker.jar" "$maven/com/github/lgooddatepicker/LGoodDatePicker/11.2.1/LGoodDatePicker-11.2.1.jar"
sha256sum --check --quiet <<SUMS
3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $work/json.jar
2fa8252f3292286376a32b5494f72890ec6a2df85e36d295960098d8dd5f8092  $work/datepicker.jar
SUMS

(cd "$work/classes" && jar xf ../json.jar && jar xf ../datepicker.jar)
find app/src/main/java demo -name '*.java' -print0 |
    xargs -0 javac --release 11 -nowarn -cp "$work/classes" -d "$work/classes"

# The client loads icons from `/resources/images`.
cp -r app/src/main/resources "$work/classes/resources"
cp -r demo/images "$work/classes/demo-images"

jar cfe docs/dimf-autoposter.jar DemoMain -C "$work/classes" .
