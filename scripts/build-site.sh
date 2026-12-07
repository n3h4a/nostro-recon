#!/usr/bin/env bash
# Builds the live dashboard into target/site: the page, sample files, and the engine compiled to
# JavaScript. Fails if the browser build ever behaves differently from the Java engine.
set -euo pipefail
cd "$(dirname "$0")/.."

mvn -B -q install -DskipTests
rm -rf target/site
mkdir -p target/site/samples
cp site/* target/site/
cp web/target/js/recon.js target/site/
cp samples/* target/site/samples/

# Parity: the JavaScript build must generate and reconcile exactly as Java does.
java -cp core/target/classes:web/target/classes com.n3h4a.recon.web.ParityFixtures target/parity.json
node scripts/check-js-parity.mjs target/site/recon.js target/parity.json
