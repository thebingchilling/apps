#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" src/io/github/titaniumlock/Passcode.java test/PasscodeTest.java
java -cp "$out" io.github.titaniumlock.PasscodeTest
