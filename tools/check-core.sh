#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
pkg=dev.takove.wristdots
src=app/src/main/java/dev/takove/wristdots
javac --release 17 -encoding UTF-8 -d "$classes" "$src/Words.java" "$src/VoiceClip.java" "$src/ReadingText.java" "$src/WristReceipt.java" core-tests/*.java
for suite in VoiceClipTest WristReceiptTest ReadCases; do
  java -Duser.language=en -ea -cp "$classes" "$pkg.$suite"
done
