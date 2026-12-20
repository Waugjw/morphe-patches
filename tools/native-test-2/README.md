# Smart Downloads 2.0 Native Test 2

The Java and Kotlin changes in the source tree describe the native conditions and cleanup hooks for YouTube Music 9.50.51. This directory preserves the separate overlay build used for the distributed test. It starts with the personal Oto Boost and playlist shelf fix bundle and edits both JVM and Android patch entry points. It does not build a new Android app or include the input bundle.

Run `bash tools/native-test-2/rebuild.sh /path/to/personal.mpp /path/to/jars` with Java 21, Python 3 and unzip. The script checks the input SHA-256, builds in a fresh temporary directory and prints the output path and DEX hashes.

Use the following jar names in the tools directory.

- cli.jar (Morphe Desktop 2.7.0 all), android.jar (com.google.android android 4.1.1.4), ecj-3.39.0.jar, asm.jar (9.7), r8.jar (8.9.35)
- bak.jar (baksmali), dex.jar (dexlib2), smali-2.5.2.jar and util-2.5.2.jar from org.smali 2.5.2
- guava.jar (31.1-jre), jcommander-1.64.jar, antlr-runtime-3.5.2.jar and stringtemplate-3.2.1.jar

Expected SHA-256 values for the rebuilt DEX files follow. ZIP timestamps can change the whole bundle hash.

```
7454581c55a56145c42ae198b5b1f25acbf88cba7c359fe052030e05ac363df5  music.dex
43cb2adedc1e608e2ea17201dc482d59c56eab366214eec1c7e280e688597609  classes.dex
```

The hook can defer native synchronization. YouTube Music controls recommendations, permissions, recent music, storage, and scheduling. The local cleanup toggle applies to Smart Downloads 1.0 only. Offline playback and background behavior require device testing.
