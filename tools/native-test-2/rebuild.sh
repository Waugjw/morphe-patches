#!/usr/bin/env bash
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
j=$(realpath "${2:?Supply the directory of build tools}")
base=$(realpath "${1:?Supply the personal MPP}")
echo "e08b82e8f2da5cd2ba757cc353f65e2573a19e150e5cfa1508b2890055757175  $base" | sha256sum -c -
work=$(mktemp -d)
echo "Build directory $work"
cd "$work"
ln -s "$base" base.mpp
mkdir helper ext extdex patchdex extedit ptedit
pkg=app/morphe/patches/music/interaction/downloads
unzip -p base.mpp "$pkg/SmartDownloadsPatchKt.class" >orig.class
unzip -p base.mpp classes.dex >patch.dex
unzip -p base.mpp extensions/music.mpe >base-music.dex
cp "$src/../../extensions/music/src/main/java/app/morphe/extension/music/patches/smartdownloads/NativeConditions.java" .
ecj() { java -jar "$j/ecj-3.39.0.jar" -proc:none -nowarn "$@"; }
music="$src/../../extensions/music/src/main/java/app/morphe/extension/music/patches"
ecj -11 -cp "$j/android.jar:$j/protobuf.jar:$j/guava.jar" -d ext NativeConditions.java "$music"/smartdownloads/PrivateTrack*.java "$src"/stubs/*.java "$music"/{HistoryCheck,HistoryCounts,HistoryIndex,HistoryScan,HistoryAccount,HistoryProfile,HistorySelector,HistoryOutcome,HistoryLog,HistoryQueue,HistoryVault,HistorySync,HistoryTransfer,HistoryCollection,HistoryManual,HistoryManualCommand,HistoryNative,ProtoMessage}.java
ecj -11 -cp "$j/cli.jar" -d helper "$src/NativeHook.java"
ecj -17 -cp "$j/asm.jar:$j/dex.jar:$j/guava.jar" -d . "$src/Edit.java" "$src/Combine.java"
java -cp ".:$j/asm.jar" Edit
java -cp "$j/r8.jar" com.android.tools.r8.D8 --min-api 26 --output extdex ext/app/morphe/extension/music/patches/smartdownloads/{NativeConditions,PrivateTrack}*.class ext/app/morphe/extension/music/patches/History*.class
java -cp "$j/r8.jar" com.android.tools.r8.D8 --min-api 26 --output patchdex "helper/$pkg/NativeHook.class"
cp=".:$j/dex.jar:$j/guava.jar:$j/util-2.5.2.jar:$j/jcommander-1.64.jar"
java -cp "$cp:$j/bak.jar" org.jf.baksmali.Main d base-music.dex -o sm
java -cp "$cp:$j/bak.jar" org.jf.baksmali.Main d patch.dex --classes "L$pkg/SmartDownloadsPatchKt;" -o pt
python3 "$src/wire.py"
for f in extedit ptedit; do
    java -cp "$cp:$j/smali-2.5.2.jar:$j/antlr-runtime-3.5.2.jar:$j/stringtemplate-3.2.1.jar" org.jf.smali.Main a -a 26 "$f" -o "$f.dex"
done
java -cp "$cp" Combine 26 music.dex base-music.dex extedit.dex extdex/classes.dex
java -cp "$cp" Combine 26 classes.dex patch.dex ptedit.dex patchdex/classes.dex
python3 "$src/bundle.py"
unzip -tq NativeSD2.mpp
sha256sum music.dex classes.dex
