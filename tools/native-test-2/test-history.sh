#!/usr/bin/env bash
set -euo pipefail
j=$(realpath "${1:?Supply the directory of test jars}")
root=$(cd "$(dirname "$0")/../.." && pwd)
src="$root/extensions/music/src"
pkg=app/morphe/extension/music/patches
out=$(mktemp -d)
cp="$out:$j/protobuf.jar:$j/junit-4.13.2.jar:$j/hamcrest-core-1.3.jar"
# The fixture calls registerVerified after session validation. Android entry points must never run.
cat >"$out/Bridge.java" <<'JAVA'
package app.morphe.extension.music.patches;
class HistorySync {
    static void kick(){throw new AssertionError();}
    static HistoryQueue current(){throw new AssertionError();}
    static HistoryQueue inSession(){throw new AssertionError();}
}
class HistoryCheck { static Object provider; }
class HistoryTransfer { static void monitor(HistoryQueue q){throw new AssertionError();} }
JAVA
java -jar "$j/ecj-3.39.0.jar" -17 -nowarn -d "$out" -cp "$cp" \
    "$src/main/java/$pkg"/{ProtoMessage,HistoryCounts,HistoryIndex,HistoryScan,HistoryAccount,HistoryProfile,HistorySelector,HistoryOutcome,HistoryQueue,HistoryVault,HistoryNative}.java "$out/Bridge.java" \
    "$src/test/java/$pkg/HistoryCountsTest.java"
java -Xmx32m -cp "$cp" org.junit.runner.JUnitCore app.morphe.extension.music.patches.HistoryCountsTest
