/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.songreplacement

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.interaction.playlisttracktap.WatchEndpointCommandBuilderFingerprint
import app.morphe.patches.music.misc.playservice.is_9_50_or_greater
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.AccessFlags

private const val DISPATCH = "Lapp/morphe/extension/music/patches/ReplacementPlayback;"

private object PlaybackStartDescription : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    filters = listOf(string("PlaybackStartDescriptor:", StringComparisonType.STARTS_WITH))
)

private object PlaybackRequest : Fingerprint(
    returnType = "V", parameters = listOf("L", "L"),
    strings = listOf("Playbackservice#startRequest called without PlaybackStartDescriptor")
)

/** Prepare the player request only. The original descriptor still builds the native playlist queue. */
internal fun hookReplacementPlayback() {
    if (!is_9_50_or_greater) return
    PlaybackStartDescription.clearMatch()
    WatchEndpointCommandBuilderFingerprint.clearMatch()
    PlaybackRequest.clearMatch()
    val start = PlaybackStartDescription.classDef
    val startCtor = start.methods.single { it.name == "<init>" && it.parameterTypes.size == 4 }
    val dataType = startCtor.parameterTypes[0].toString()
    val commandType = startCtor.parameterTypes[2].toString()
    val contextType = startCtor.parameterTypes[3].toString()
    val startData = start.fields.single { it.type == dataType }
    val originalCommand = start.fields.single { it.type == commandType }
    val mode = Fingerprint(definingClass = start.type, name = "<init>",
        parameters = startCtor.parameterTypes.map { it.toString() },
        filters = listOf(fieldAccess(opcode = Opcode.IPUT, type = "I")))
        .instructionMatches.single().fieldReference
    val watchType = WatchEndpointCommandBuilderFingerprint.instructionMatches.first().fieldReference.definingClass
    val convert = Fingerprint(classFingerprint = WatchEndpointCommandBuilderFingerprint,
        parameters = listOf("Ljava/lang/Object;"), returnType = dataType,
        filters = listOf(checkCast(watchType))).originalMethod
    val watchCommand = Fingerprint(definingClass = start.type, parameters = listOf(dataType),
        returnType = commandType).originalMethod
    val contextCtor = app.morphe.patcher.patch.classDefBy(contextType).methods.single {
        it.name == "<init>" && it.parameterTypes == List(5) { "Lj$/util/Optional;" }
    }
    // These mutable request fields include the native playback correlation token.
    val requestState = start.fields.filter { it != startData && it != originalCommand &&
        !AccessFlags.STATIC.isSet(it.accessFlags) && !AccessFlags.FINAL.isSet(it.accessFlags) }
    val copyState = requestState.joinToString("\n") {
        val suffix = if (it.type.startsWith("L") || it.type.startsWith("[")) "-object"
            else if (it.type == "Z") "-boolean" else ""
        "iget$suffix v3, p0, $it\niput$suffix v3, v0, $it"
    }
    val access = "${DISPATCH.removeSuffix(";")}\$Descriptor;"
    start.addPatchInterface(access, "patch_manualWatchCommand", """
        iget-object v0, p0, $startData
        if-eqz v0, :original
        invoke-static { v0 }, $watchCommand
        move-result-object v0
        if-nez v0, :serialize
        :original
        iget-object v0, p0, $originalCommand
        if-nez v0, :serialize
        const/4 v0, 0
        new-array v0, v0, [B
        return-object v0
        :serialize
        invoke-virtual { v0 }, $commandType->toByteArray()[B
        move-result-object v0
        return-object v0
    """)
    start.addPatchInterface(access, "patch_manualOriginalCommand", """
        iget-object v0, p0, $originalCommand
        if-eqz v0, :empty
        invoke-virtual { v0 }, $commandType->toByteArray()[B
        move-result-object v0
        return-object v0
        :empty
        const/4 v0, 0
        new-array v0, v0, [B
        return-object v0
    """)
    start.addPatchInterface(access, "patch_manualPlayback", """
        sget-object v0, ${protoDefaultInstance(watchType)}
        invoke-static {}, $GET_GENERATED_REGISTRY
        move-result-object v1
        invoke-static { v0, p1, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
        move-result-object v0
        invoke-static { v0 }, $convert
        move-result-object v1
        sget-object v2, ${protoDefaultInstance(commandType)}
        invoke-virtual { v2, p1 }, $commandType->patch_createReplacementTrackCommand([B)Ljava/lang/Object;
        move-result-object v2
        check-cast v2, $commandType
        new-instance v3, $contextType
        invoke-static {}, Lj$/util/Optional;->empty()Lj$/util/Optional;
        move-result-object v4
        move-object v5, v4
        move-object v6, v4
        move-object v7, v4
        move-object v8, v4
        invoke-direct/range { v3 .. v8 }, $contextCtor
        move-object v4, v3
        iget v3, p0, $mode
        new-instance v0, ${start.type}
        invoke-direct { v0, v1, v3, v2, v4 }, $startCtor
        $copyState
        return-object v0
    """)
    val request = PlaybackRequest.method
    check(request.parameterTypes[0].toString() == start.type)
    request.addInstructions(0, """
        invoke-static { p1 }, $DISPATCH->prepare(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object p1
        check-cast p1, ${start.type}
    """)
}
