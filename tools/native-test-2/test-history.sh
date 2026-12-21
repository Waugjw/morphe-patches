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
    static boolean claim(HistoryQueue q){return false;}
    static HistoryQueue queue; static Object boundStore(){return null;}
    static boolean enabled(){return false;}
    static void kick(){throw new AssertionError();}
    static HistoryQueue current(){return queue;}
    static HistoryQueue inSession(){throw new AssertionError();}
}
class HistoryCheck { static String active(Object o) throws Exception {return HistoryAccount.key(o.getClass().getMethod("e").invoke(o));} static Object provider; }
class HistoryTransfer { static Object index; static Object library(Object o){return index;} static void monitor(HistoryQueue q){throw new AssertionError();} }
JAVA
cat >"$out/Log.java" <<'JAVA'
package android.util;
public final class Log {
 public static final java.util.List<String> lines=new java.util.ArrayList<>();
 public static int i(String tag,String line){lines.add(tag+" "+line);return 0;}
}
JAVA
cat >"$out/Logger.java" <<'JAVA'
package app.morphe.extension.shared;
public final class Logger {
 public interface LogMessage { String buildMessageString(); }
 public static final java.util.List<String> lines=new java.util.ArrayList<>();
 public static boolean isDebugEnabled(){return true;}
 public static void printDebug(LogMessage msg){lines.add(msg.buildMessageString());}
}
JAVA
cat >"$out/LogTest.java" <<'JAVA'
package app.morphe.extension.music.patches;
import static org.junit.Assert.*;
import org.junit.Test;
public class LogTest {
 @Test public void disabledAndBoundedDualOutput() {
    HistoryLog.event("OFF_IGNORED");
    HistoryLog.enable(true);
    for(int i=0;i<200;i++) HistoryLog.event("DISPATCHED");
    assertEquals(2,android.util.Log.lines.size());
    for(int i=0;i<200;i++) HistoryLog.event("test="+i);
    HistoryLog.enable(false);
    HistoryLog.event("DISABLED");
    assertEquals(40,android.util.Log.lines.size());
    var debug=app.morphe.extension.shared.Logger.lines;
    assertEquals(40,debug.size());
    assertTrue(debug.get(1).startsWith("[MorpheSD2] trial="));
    assertTrue(android.util.Log.lines.get(1).startsWith("MorpheSD2 trial="));
    assertTrue(debug.get(1).contains("time_ms="));
 }
}
JAVA
java -jar "$j/ecj-3.39.0.jar" -17 -nowarn -d "$out" -cp "$cp" \
    "$src/main/java/$pkg"/{ProtoMessage,HistoryCounts,HistoryIndex,HistoryScan,HistoryAccount,HistoryProfile,HistorySelector,HistoryOutcome,HistoryLog,HistoryQueue,HistoryVault,HistoryCollection,HistoryManualCommand,HistoryNative}.java "$out"/*.java \
    "$src/main/java/$pkg/smartdownloads/PrivateTrackJobPolicy.java" "$src/test/java/$pkg/HistoryCountsTest.java"
java -Xmx32m -cp "$cp" org.junit.runner.JUnitCore app.morphe.extension.music.patches.HistoryCountsTest app.morphe.extension.music.patches.LogTest
