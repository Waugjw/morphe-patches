/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.songreplacement

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.misc.playservice.is_9_50_or_greater
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import com.android.tools.smali.dexlib2.Opcode
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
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
    PlaybackRequest.clearMatch()
    val start = PlaybackStartDescription.classDef
    val startCtor = start.methods.single { it.name == "<init>" && it.parameterTypes.size == 4 }
    val dataType = startCtor.parameterTypes[0].toString()
    val commandType = startCtor.parameterTypes[2].toString()
    val contextType = startCtor.parameterTypes[3].toString()
    val requestContext = start.fields.single { it.type == contextType }
    val mode = Fingerprint(definingClass = start.type, name = "<init>",
        parameters = startCtor.parameterTypes.map { it.toString() },
        filters = listOf(fieldAccess(opcode = Opcode.IPUT, type = "I")))
        .instructionMatches.single().fieldReference
    val startData = start.fields.single { it.type == dataType }
    val originalCommand = start.fields.single { it.type == commandType }
    // The native copy builder keeps request policy and WatchNext context, and embeds
    // the media command into local data. The descriptor's original command remains
    // the playlist command: it is also consumed by native queue/session listeners.
    val copy = Fingerprint(definingClass = start.type, parameters = listOf(), returnType = "L",
        custom = { method, _ -> method.returnType != "Ljava/lang/String;" },
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = dataType),
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = commandType)
        )).originalMethod
    val builder = app.morphe.patcher.patch.classDefBy(copy.returnType)
    val builderData = builder.fields.single { it.type == dataType }
    val builderCommand = builder.fields.single { it.type == commandType }
    val build = builder.methods.single { it.parameterTypes.isEmpty() && it.returnType == start.type }
    val duration = Fingerprint(definingClass = start.type, parameters = listOf(),
        returnType = "Lj$/time/Duration;", filters = listOf(
            methodCall(definingClass = start.type, parameters = listOf(), returnType = "Z"),
            methodCall(definingClass = start.type, parameters = listOf(), returnType = "J"),
            methodCall(definingClass = "Lj$/time/Duration;", name = "ofMillis")
        ))
    val hasPosition = duration.instructionMatches[0].methodReference
    val getPosition = duration.instructionMatches[1].methodReference
    val positionData = Fingerprint(definingClass = start.type, name = getPosition.name,
        parameters = listOf(), returnType = "J",
        filters = listOf(fieldAccess(opcode = Opcode.IGET_WIDE, definingClass = dataType, type = "J")))
        .instructionMatches.single().fieldReference
    val builderPosition = Fingerprint(definingClass = builder.type, name = build.name,
        parameters = listOf(), returnType = start.type, filters = listOf(
            fieldAccess(opcode = Opcode.IGET_WIDE, definingClass = builder.type, type = "J"),
            fieldAccess(opcode = Opcode.IPUT_WIDE, reference = positionData, location = MatchAfterWithin(16))
        )).instructionMatches.first().fieldReference
    val watchCommand = Fingerprint(definingClass = start.type, isStatic = true,
        parameters = listOf(dataType), returnType = commandType).originalMethod
    // These mutable request fields include the native playback correlation token.
    val requestState = start.fields.filter { it != startData && it != originalCommand &&
        !AccessFlags.STATIC.isSet(it.accessFlags) && !AccessFlags.FINAL.isSet(it.accessFlags) }
    val copyState = requestState.joinToString("\n") {
        val suffix = if (it.type.startsWith("L") || it.type.startsWith("[")) "-object"
            else if (it.type == "Z") "-boolean" else ""
        "iget$suffix v4, p0, $it\niput$suffix v4, v0, $it"
    }
    val queueOrigin = ImmutableField(start.type, "patch_manualQueueSource", start.type,
        AccessFlags.PRIVATE.value, null, null, null).toMutable()
    start.instanceFields.add(queueOrigin)
    val access = "${DISPATCH.removeSuffix(";")}\$Descriptor;"
    start.addPatchInterface(access, "patch_manualQueueOrigin", """
        iget-object v0, p0, $queueOrigin
        if-nez v0, :source
        move-object v0, p0
        :source
        return-object v0
    """)
    start.addPatchInterface(access, "patch_manualSetQueueOrigin", """
        sget-object v0, ${protoDefaultInstance(commandType)}
        invoke-static {}, $GET_GENERATED_REGISTRY
        move-result-object v1
        invoke-static { v0, p2, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
        move-result-object v0
        check-cast v0, $commandType
        iput-object v0, p0, $originalCommand
        check-cast p1, ${start.type}
        iput-object p1, p0, $queueOrigin
        return-void
    """)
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
    start.addPatchInterface(access, "patch_manualPlaylistOrigin", """
        sget-object v2, ${protoDefaultInstance(commandType)}
        invoke-virtual { v2, p1 }, $commandType->patch_createReplacementTrackCommand([B)Ljava/lang/Object;
        move-result-object v2
        check-cast v2, $commandType
        invoke-virtual { p0 }, $copy
        move-result-object v1
        const/4 v3, 0
        iput-object v3, v1, $builderData
        iput-object v2, v1, $builderCommand
        # The Watch converter truncates fractional seconds. Preserve the native milliseconds.
        invoke-virtual { p0 }, $hasPosition
        move-result v3
        if-eqz v3, :no_position
        invoke-virtual { p0 }, $getPosition
        move-result-wide v3
        iput-wide v3, v1, $builderPosition
        :no_position
        invoke-virtual { v1 }, $build
        move-result-object v0
        # Change only Next identity, retaining the native request/transfer policy.
        iget-object v1, v0, $startData
        iget-object v2, v0, $originalCommand
        iget v3, p0, $mode
        iget-object v4, p0, $requestContext
        new-instance v0, ${start.type}
        invoke-direct { v0, v1, v3, v2, v4 }, $startCtor
        $copyState
        return-object v0
    """)
    start.addPatchInterface(access, "patch_manualPlayback", """
        sget-object v2, ${protoDefaultInstance(commandType)}
        invoke-virtual { v2, p1 }, $commandType->patch_createReplacementTrackCommand([B)Ljava/lang/Object;
        move-result-object v2
        check-cast v2, $commandType
        invoke-virtual { p0 }, $copy
        move-result-object v1
        const/4 v3, 0
        iput-object v3, v1, $builderData
        iput-object v2, v1, $builderCommand
        # The Watch converter truncates fractional seconds. Preserve the native milliseconds.
        invoke-virtual { p0 }, $hasPosition
        move-result v3
        if-eqz v3, :no_position
        invoke-virtual { p0 }, $getPosition
        move-result-wide v3
        iput-wide v3, v1, $builderPosition
        :no_position
        invoke-virtual { v1 }, $build
        move-result-object v0
        # The builder reads the target Watch's default mode. Keep the source request policy.
        iget-object v1, v0, $startData
        iget v3, p0, $mode
        iget-object v2, p0, $originalCommand
        iget-object v4, p0, $requestContext
        new-instance v0, ${start.type}
        invoke-direct { v0, v1, v3, v2, v4 }, $startCtor
        $copyState
        iget-object v4, p0, $queueOrigin
        if-nez v4, :origin
        move-object v4, p0
        :origin
        iput-object v4, v0, $queueOrigin
        return-object v0
    """)
    // The ordinary and streaming GetWatch paths both derive Next identity from
    // local media data, not the original command. Route only these consumers.
    val nextDispatch = Fingerprint(returnType = "V", strings = listOf("wn_s"), filters = listOf(
        methodCall(opcode = Opcode.INVOKE_STATIC_RANGE, parameters = listOf(
            "L", "L", "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;", "I",
            "Ljava/lang/String;", "[B", "Lj$/util/Optional;", "Lj$/util/Optional;", "Lj$/util/Optional;", "L"
        ), returnType = "L")
    ))
    val nextFactory = nextDispatch.instructionMatches.single().methodReference
    val next = Fingerprint(definingClass = nextDispatch.classDef.type, returnType = "V",
        parameters = listOf(start.type, "L", "L"),
        filters = listOf(methodCall(reference = nextDispatch.originalMethod))).method
    next.addInstructions(0, """
        invoke-static { p1 }, $DISPATCH->queueOrigin(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object p1
        check-cast p1, ${start.type}
    """)
    val streaming = Fingerprint(parameters = listOf(), returnType = "L", filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = start.type),
        methodCall(reference = nextFactory)
    ))
    val load = streaming.instructionMatches.first()
    val register = (load.instruction as TwoRegisterInstruction).registerA
    streaming.method.addInstructions(load.index + 1, """
        invoke-static { v$register }, $DISPATCH->queueOrigin(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v$register
        check-cast v$register, ${start.type}
    """)
    val request = PlaybackRequest.method
    check(request.parameterTypes[0].toString() == start.type)
    request.addInstructions(0, """
        invoke-static { p1 }, $DISPATCH->prepare(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object p1
        check-cast p1, ${start.type}
    """)
}
