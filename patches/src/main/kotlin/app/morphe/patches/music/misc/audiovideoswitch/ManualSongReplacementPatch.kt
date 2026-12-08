package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.patcher.literal
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import com.android.tools.smali.dexlib2.Opcode
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.interaction.downloads.MusicMenuBottomSheetItemsFingerprint
import app.morphe.patches.music.interaction.downloads.MenuItemClickFingerprint
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.morphe.patches.music.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.music.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.music.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.music.misc.album.WatchNextResponseModelConstructorFingerprint
import app.morphe.patcher.patch.patch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.music.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.music.interaction.playlisttracktap.playlistTrackTapPatch
import app.morphe.patches.music.interaction.jam.concreteImplementationsOf
import app.morphe.patches.music.interaction.jam.queueItemConstructorFingerprint
import app.morphe.patcher.patch.classDefBy
import com.android.tools.smali.dexlib2.AccessFlags
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.layout.playlisttags.MenuBottomSheetItemsFingerprint
import app.morphe.patches.music.layout.playlisttags.MenuBottomSheetOnStartFingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.findFreeRegister
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

// Resolve the native renderer class from its registered protobuf extension.
private object PlaylistShelfExtension : Fingerprint(
    name = "<clinit>",
    filters = listOf(opcode(Opcode.CONST_CLASS), literal(161_429_595)),
)

private object PlaylistShelfBind : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(checkCast({ PlaylistShelfExtension.instructionMatches.first().instruction
        .getReference<TypeReference>()!!.type }), string("isDraggable"),
        string("sectionControllerPosition"), string("carouselItemWidth"), string("backgroundColor")),
)

val manualSongReplacementPatch = patch(
    name = "Manual song replacement",
    description = "Replaces a selected local queue entry with a YouTube or YouTube Music link.",
    default = false,
) {
    dependsOn(
        fixProtoLibraryPatch, mediaSessionHookPatch, enableAudioVideoSwitchPatch, playlistTrackTapPatch, elementProtoParserHookPatch,
        patch {
            execute {
                copyResources("manualsongreplacement", ResourceGroup("drawable", "morphe_replace_song_swap.xml"))
            }
        },
    )
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    execute {
        val preview = "Lapp/morphe/extension/music/patches/ReplacementPreview;"
        addSetMetadataWithSessionHook("$preview->metadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V")
        addSetPlaybackStateHook("$preview->state(Landroid/media/session/PlaybackState;)V")
        hookElement("Lapp/morphe/extension/music/patches/PlaylistDisplay;->element")
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_manual_replacement"),
            NonInteractivePreference("morphe_music_clear_replacements", titleKey = null, summaryKey = null,
                tag = "app.morphe.extension.music.patches.ClearPlaylistMappingsPreference", selectable = true),
        )
        // Reuse the watch-next model constructor already fingerprinted by Play album songs.
        WatchNextResponseModelConstructorFingerprint.let { fp ->
            val model = fp.method
            val response = model.parameterTypes.single().toString()
            val prepare = fp.classDef.addMethod(
                name = "patch_prepareManualReplacementResponse",
                accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
                parameters = listOf(response),
                returnType = response,
                smali = """
                    invoke-static { p0 }, Lapp/morphe/extension/music/patches/NativePlaylistReplacement;->rewrite(Ljava/lang/Object;)[B
                    move-result-object v0
                    if-eqz v0, :original
                    sget-object v1, ${protoDefaultInstance(response)}
                    invoke-static { }, $GET_GENERATED_REGISTRY
                    move-result-object v2
                    invoke-static { v1, v0, v2 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                    move-result-object v0
                    check-cast v0, $response
                    return-object v0
                    :original
                    return-object p0
                """
            )
            model.addInstructions(0, """
                invoke-static { p1 }, $prepare
                move-result-object p1
            """)
        }
        // Keep native row identity available to the existing local-queue fallback.
        val queue = audioVideoQueueAbi
        val implementations = concreteImplementationsOf(queue.itemType)
        val constructor = queueItemConstructorFingerprint(
            implementations.map { it.type }.toSet(),
            classDefBy(queue.managerType).fields.map { it.type }.toSet(),
        ).originalMethod
        val proto = constructor.parameterTypes[1].toString()
        val payloads = implementations.mapNotNull { impl ->
            val field = impl.fields.singleOrNull { it.type == proto && !AccessFlags.STATIC.isSet(it.accessFlags) }
            field?.let { impl.type to it }
        }
        require(payloads.any { (type, _) -> type == constructor.definingClass }) {
            "Missing or ambiguous native playlist payload on ${constructor.definingClass}"
        }
        payloads.forEach { (type, field) ->
            mutableClassDefBy(type).addPatchInterface(
                "Lapp/morphe/extension/music/patches/PlaylistReplacement\$Row;",
                "patch_playlistPayload",
                "iget-object v0, p0, $field\nreturn-object v0",
            )
        }
        PlaylistShelfBind.let { fp ->
            val bind = fp.method
            val row = fp.instructionMatches.first().instruction.getReference<TypeReference>()!!.type
            val context = bind.parameterTypes.first()
            val holder = "Lapp/morphe/extension/music/patches/PlaylistShelfBinding\$Holder;"
            fp.classDef.addPatchInterface(holder, "patch_rebindPlaylistRow", """
                check-cast p1, $context
                invoke-virtual { p0, p1, p2 }, $bind
                return-void
            """)
            val transform = fp.classDef.addMethod(
                name = "patch_preparePlaylistRow",
                accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
                parameters = listOf(fp.classDef.type, context.toString(), "Ljava/lang/Object;"),
                returnType = "Ljava/lang/Object;",
                smali = """
                    invoke-static { p0, p1, p2 }, Lapp/morphe/extension/music/patches/PlaylistShelfBinding;->bind(${holder}Ljava/lang/Object;Ljava/lang/Object;)[B
                    move-result-object v0
                    if-eqz v0, :original
                    sget-object v1, ${protoDefaultInstance(row)}
                    invoke-static { }, $GET_GENERATED_REGISTRY
                    move-result-object v2
                    invoke-static { v1, v0, v2 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                    move-result-object p2
                    :original
                    return-object p2
                """
            )
            bind.addInstructions(0, """
                invoke-static/range { p0 .. p2 }, $transform
                move-result-object p2
            """)
        }
        val replacement = "Lapp/morphe/extension/music/patches/PlaylistReplacement;"
        MusicMenuBottomSheetItemsFingerprint.let { fp ->
            val menu = fp.instructionMatches.first().fieldReference
            val item = fp.instructionMatches[3].instruction.getReference<TypeReference>()!!.type
            val insert = fp.classDef.addMethod(
                name = "patch_manualReplacementItems",
                accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
                parameters = listOf("Ljava/util/List;", fp.classDef.type),
                returnType = "Ljava/util/List;",
                smali = """
                    iget-object v0, p1, $menu
                    invoke-static { v0 }, $replacement->menuItem(Ljava/lang/Object;)[B
                    move-result-object v0
                    if-eqz v0, :original
                    sget-object v1, ${protoDefaultInstance(item)}
                    invoke-static { v1, v0 }, ${parseByteArrayMethodRef.get()!!}
                    move-result-object v0
                    invoke-static { p0, v0 }, $replacement->insertItem(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;
                    move-result-object p0
                    :original
                    return-object p0
                """
            )
            val iterator = fp.instructionMatches[1]
            val list = iterator.instruction.registersUsed.first()
            fp.method.cloneParameters().apply {
                // cloneParameters prepends moves; locate the iterator in the cloned implementation.
                val index = implementation!!.instructions.indexOfFirst {
                    it.getReference<com.android.tools.smali.dexlib2.iface.reference.MethodReference>() == iterator.methodReference
                }
                require(index >= 0)
                addInstructions(index, """
                    invoke-static { v$list, p0 }, $insert
                    move-result-object v$list
                """)
            }
        }
        MenuItemClickFingerprint.let { fp ->
            val field = fp.instructionMatches.first().fieldReference
            val register = fp.method.findFreeRegister(0)
            fp.method.addInstructions(0, """
                iget-object v$register, p0, $field
                invoke-static { v$register }, $replacement->menuClick(Ljava/lang/Object;)V
            """)
        }
    }
}
