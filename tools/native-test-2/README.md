# History Check 2 on Smart Downloads 2.0 Native Test 2

The Java and Kotlin changes in the source tree describe the native conditions and cleanup hooks for YouTube Music 9.50.51. This directory preserves the separate overlay build used for the distributed test. It starts with the personal Oto Boost and playlist shelf fix bundle and edits both JVM and Android patch entry points. It does not build a new Android app or include the input bundle.

Run `bash tools/native-test-2/rebuild.sh /path/to/personal.mpp /path/to/jars` with Java 21, Python 3 and unzip. The script checks the input SHA-256, builds in a fresh temporary directory and prints the output path and DEX hashes.

Use the following jar names in the tools directory.

- cli.jar (Morphe Desktop 2.7.0 all), android.jar (com.google.android android 4.1.1.4), ecj-3.39.0.jar, asm.jar (9.7), r8.jar (8.9.35)
- bak.jar (baksmali), dex.jar (dexlib2), smali-2.5.2.jar and util-2.5.2.jar from org.smali 2.5.2
- protobuf.jar (protobuf-javalite 4.29.3)
- guava.jar (31.1-jre), jcommander-1.64.jar, antlr-runtime-3.5.2.jar and stringtemplate-3.2.1.jar

Expected SHA-256 values for the rebuilt DEX files follow. ZIP timestamps can change the whole bundle hash.

```
a197f6f40761951dbb0e7a78ad57680fcbe350b70632df23b22f2fb9197ff889  music.dex
d747a100720e0c120d9b52d9fb80d8ddf73fd4c5b420c2799c5f9bcf043c848f  classes.dex
```

The hook can defer native synchronization. YouTube Music controls recommendations, permissions, recent music, storage, and scheduling. The local cleanup toggle applies to Smart Downloads 1.0 only. Offline playback and background behavior require device testing.

Run `bash tools/native-test-2/test-history.sh /path/to/jars` with the listed compiler, protobuf.jar, junit-4.13.2.jar and hamcrest-core-1.3.jar. The tests use simulated responses. The stubs are compile-time declarations only. Select Android Auto and Smart downloads when testing the history reader. The reader follows recognized continuations in the current session. It cannot establish that the server exposed the entire account history.
