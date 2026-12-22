#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
pkg=dev.takove.wristdots
src=app/src/main/java/dev/takove/wristdots
javac --release 17 -encoding UTF-8 -d "$classes" "$src/Words.java" "$src/VoiceClip.java" "$src/SpeechMeter.java" "$src/Reaction.java" "$src/ReadingText.java" "$src/WristReceipt.java" \
  "$src/CallAttempt.java" "$src/VoiceTurn.java" "$src/Preflight.java" "$src/PlaybackClock.java" \
  "$src/SpeechLevel.java" "$src/ToneCheck.java" core-tests/*.java
for suite in VoiceClipTest ReactionTest WristReceiptTest ReadCases VoiceTurnTest PlaybackClockTest SpeechLevelTest CallAttemptTest PreflightTest; do
  java -Duser.language=en -ea -cp "$classes" "$pkg.$suite"
done
for suite in VoiceTurnTest PreflightTest; do
  java -Duser.language=es -ea -cp "$classes" "$pkg.$suite"
done
