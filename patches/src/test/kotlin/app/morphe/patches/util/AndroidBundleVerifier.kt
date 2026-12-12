package app.morphe.patches.util

import app.morphe.patcher.patch.loadPatchesFromJar
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import java.io.File
import java.util.jar.JarFile

/** Checks the Android artifact after buildAndroid, rather than accepting a JVM-only bundle. */
object AndroidBundleVerifier {
    @JvmStatic
    fun main(args: Array<String>) {
        val bundle = File(args.single())
        JarFile(bundle).use { jar ->
            val dexEntries = jar.entries().asSequence()
                .filter { it.name.matches(Regex("classes(?:[2-9]|[1-9][0-9]+)?\\.dex")) }.toList()
            check(dexEntries.isNotEmpty()) { "Missing root classes.dex: this bundle cannot load in Manager" }
            val types = dexEntries.flatMap { entry ->
                check(entry.size > 0) { "Empty DEX: ${entry.name}" }
                jar.getInputStream(entry).buffered().use {
                    DexBackedDexFile.fromInputStream(Opcodes.getDefault(), it).classes.map { cls -> cls.type }
                }
            }.toSet()
            val index = jar.getJarEntry("META-INF/morphe/patch-classes")
                ?: error("Missing patch class index")
            val holders = jar.getInputStream(index).bufferedReader().use { it.readLines() }
                .filter { it.isNotBlank() && !it.contains('=') }
            check(holders.isNotEmpty()) { "Empty patch class index" }
            val missing = holders.filter { "L${it.replace('.', '/')};" !in types }
            check(missing.isEmpty()) { "Indexed patch holders missing from Android DEX: $missing" }
            check(jar.manifest.mainAttributes.getValue("Patcher-Version") == "2.9.0")
            check(jar.manifest.mainAttributes.getValue("Version") == "2.6.0-dev.11")
            val patches = loadPatchesFromJar(setOf(bundle))
            check(patches.isNotEmpty()) { "Zero patches loaded" }
            for (name in listOf("Manual song replacement", "Playback speed", "Crossfade", "Smart loudness control")) {
                check(patches.any { it.name == name }) { "Missing patch: $name" }
            }
            println("Android bundle verified: ${dexEntries.size} root DEX, ${holders.size} indexed holders, ${patches.size} named patches")
        }
    }
}
