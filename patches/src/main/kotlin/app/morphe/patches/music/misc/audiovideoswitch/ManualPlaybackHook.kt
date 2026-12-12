package app.morphe.patches.music.misc.audiovideoswitch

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

private const val DISPATCH = "Lapp/morphe/extension/music/patches/ManualPlaybackDispatch;"

private object PlaybackStartDescription : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    filters = listOf(string("PlaybackStartDescriptor:", StringComparisonType.STARTS_WITH))
)

private object PlayerFetcherDescription : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    filters = listOf(string("PlayerFetcherDescriptor{playbackStartDescriptor=", StringComparisonType.STARTS_WITH))
)

/** Prepare the player request only. The original descriptor still builds the native playlist queue. */
internal fun hookManualPlayback() {
    if (!is_9_50_or_greater) return
    PlaybackStartDescription.clearMatch()
    WatchEndpointCommandBuilderFingerprint.clearMatch()
    PlayerFetcherDescription.clearMatch()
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
    val access = "${DISPATCH.removeSuffix(";")}\$Descriptor;"
    start.addPatchInterface(access, "patch_manualWatchCommand", """
        iget-object v0, p0, $startData
        invoke-static { v0 }, $watchCommand
        move-result-object v0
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
        iget v3, p0, $mode
        new-instance v4, $contextType
        invoke-direct { v4 }, $contextType-><init>()V
        new-instance v5, ${start.type}
        invoke-direct { v5, v1, v3, v2, v4 }, $startCtor
        return-object v5
    """)
    val fetcher = PlayerFetcherDescription.classDef
    val fetchCtor = fetcher.methods.single { it.name == "<init>" &&
        it.parameterTypes.size == 4 && it.parameterTypes[0].toString() == start.type }
    fetchCtor.addInstructions(0, """
        invoke-static { p1 }, $DISPATCH->prepare(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object p1
        check-cast p1, ${start.type}
    """)
}
