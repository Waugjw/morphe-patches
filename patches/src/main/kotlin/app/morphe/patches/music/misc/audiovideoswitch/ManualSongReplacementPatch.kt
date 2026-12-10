package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patches.music.video.quality.MenuSheetShowMenuFingerprint
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import com.android.tools.smali.dexlib2.Opcode
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.interaction.downloads.MusicMenuBottomSheetItemsFingerprint
import app.morphe.patches.music.interaction.downloads.MenuItemClickFingerprint
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.morphe.patches.music.video.speed.RenderedPlayerMenuFingerprint
import app.morphe.patches.music.misc.album.WatchNextResponseModelConstructorFingerprint
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.music.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.music.interaction.playlisttracktap.playlistTrackTapPatch
import app.morphe.patches.music.interaction.jam.QueueItemImplementationFingerprint
import app.morphe.patches.music.interaction.jam.QueueItemConstructorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.findFreeRegister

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
        string("sectionControllerPosition"), string("backgroundColor")),
)

private object WrappedPlaylistShelfBind : Fingerprint(
    returnType = "V", parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT, type = {
        PlaylistShelfExtension.instructionMatches.first().instruction.getReference<TypeReference>()!!.type
    }), string("isDraggable"), string("sectionControllerPosition"), string("backgroundColor")),
)

val manualSongReplacementPatch = patch(
    name = "Manual song replacement",
    description = "Replaces playlist tracks locally using YouTube or YouTube Music links.",
    default = false,
) {
    dependsOn(
        fixProtoLibraryPatch, enableAudioVideoSwitchPatch, playlistTrackTapPatch, elementProtoParserHookPatch,
    )
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    execute {
        hookPlaylistMenuContext(PlaylistShelfBind.instructionMatches.first().instruction.getReference<TypeReference>()!!.type)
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
                    :parse
                    invoke-static { v1, v0, v2 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                    move-result-object v0
                    check-cast v0, $response
                    :parsed
                    return-object v0
                    :invalid
                    move-exception v0
                    :original
                    return-object p0
                    .catch Ljava/lang/Exception; {:parse .. :parsed} :invalid
                """
            )
            model.addInstructions(0, """
                invoke-static/range { p1 .. p1 }, $prepare
                move-result-object p1
            """)
        }
        // Keep native row identity available to the existing local-queue fallback.
        val implementations = QueueItemImplementationFingerprint.matchAll()
            .map { it.originalClassDef }.distinctBy { it.type }
        val constructor = QueueItemConstructorFingerprint.originalMethod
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
        listOfNotNull(PlaylistShelfBind.match(), WrappedPlaylistShelfBind.matchOrNull()).forEach { fp ->
            val bind = fp.method
            val row = PlaylistShelfExtension.instructionMatches.first().instruction.getReference<TypeReference>()!!.type
            val wrapped = fp.instructionMatches.first().instruction.getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()
            val readRow = if (wrapped == null) "move-object v0, p2" else """
                move-object v0, p2
                check-cast v0, ${wrapped.definingClass}
                iget-object v0, v0, $wrapped
            """
            val wrapRow = if (wrapped == null) "" else {
                val ctor = mutableClassDefBy(wrapped.definingClass).methods.single {
                    it.name == "<init>" && it.parameterTypes.size == 2 && it.parameterTypes.first() == row
                }
                """
                    check-cast v0, $row
                    new-instance v1, ${wrapped.definingClass}
                    const/4 v2, 0
                    invoke-direct { v1, v0, v2 }, $ctor
                    move-object v0, v1
                """
            }
            val context = bind.parameterTypes.first()
            val holder = "Lapp/morphe/extension/music/patches/PlaylistShelfBinding\$Holder;"
            val root = fp.classDef.methods.single { it.parameterTypes.isEmpty() && it.returnType == "Landroid/view/View;" }
            fp.classDef.addPatchInterface(holder, "patch_playlistRowRoot", """
                invoke-virtual { p0 }, $root
                move-result-object v0
                return-object v0
            """)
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
                    $readRow
                    invoke-static { p0, p1, p2, v0 }, Lapp/morphe/extension/music/patches/PlaylistShelfBinding;->bind(${holder}Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)[B
                    move-result-object v0
                    if-eqz v0, :original
                    sget-object v1, ${protoDefaultInstance(row)}
                    invoke-static { }, $GET_GENERATED_REGISTRY
                    move-result-object v2
                    :parse
                    invoke-static { v1, v0, v2 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                    move-result-object v0
                    $wrapRow
                    :parsed
                    return-object v0
                    :invalid
                    move-exception v0
                    :original
                    return-object p2
                    .catch Ljava/lang/Exception; {:parse .. :parsed} :invalid
                """
            )
            bind.addInstructions(0, """
                invoke-static/range { p0 .. p2 }, $transform
                move-result-object p2
            """)
        }
        val replacement = "Lapp/morphe/extension/music/patches/PlaylistReplacement;"
        MusicMenuBottomSheetItemsFingerprint.let { fp ->
            fp.clearMatch()
            val menu = fp.instructionMatches.first().fieldReference
            val item = fp.instructionMatches[3].instruction.getReference<TypeReference>()!!.type
            val menuType = fp.originalMethod.implementation!!.instructions.first {
                it.opcode == Opcode.CHECK_CAST
            }.getReference<TypeReference>()!!.type
            val insert = fp.classDef.addMethod(
                name = "patch_manualReplacementItems",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                parameters = listOf("Ljava/util/List;", "Ljava/lang/Object;"),
                returnType = "Ljava/util/List;",
                smali = """
                    invoke-static { p1 }, $replacement->menuItem(Ljava/lang/Object;)[B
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
            // The legacy sheet rebuilds the menu from the filtered items and header only.
            // Consume the validated source before its top-level unknown fields are discarded.
            MenuSheetShowMenuFingerprint.method.let { show ->
                val code = show.implementation!!.instructions
                val filter = code.indexOfFirst {
                    val ref = it.getReference<MethodReference>()
                    ref?.returnType == "Ljava/util/List;" && ref.parameterTypes == listOf(menuType, "Ljava/lang/Object;")
                }
                check(filter >= 0 && code[filter + 1].opcode == Opcode.MOVE_RESULT_OBJECT)
                val original = (code[filter] as FiveRegisterInstruction).registerD
                val filtered = code[filter + 1].registersUsed.single()
                check(original != filtered && code[filter + 2].getReference<MethodReference>()
                    ?.parameterTypes == listOf("Ljava/lang/Iterable;"))
                show.addInstructions(filter + 2, """
                    invoke-static { v$filtered, v$original }, $insert
                    move-result-object v$filtered
                """)
            }
            val iterator = fp.instructionMatches[1]
            val list = iterator.instruction.registersUsed.first()
            val originalSize = fp.method.implementation!!.instructions.size
            fp.method.cloneParameters().apply {
                val index = iterator.index + implementation!!.instructions.size - originalSize
                check(implementation!!.instructions[index].getReference<
                    com.android.tools.smali.dexlib2.iface.reference.MethodReference>() == iterator.methodReference)
                addInstructionsAtControlFlowLabel(index, """
                    move-object/from16 t0, v$list
                    move-object/from16 t1, p0
                    iget-object t1, t1, $menu
                    invoke-static { t0, t1 }, $insert
                    move-result-object v$list
                """)
            }
            // The newer bottom sheet binds native and Litho rows without calling the legacy builder.
            RenderedPlayerMenuFingerprint.clearMatch()
            RenderedPlayerMenuFingerprint.matchOrNull()?.let { modern ->
                val menuField = modern.classDef.fields.single { it.type == menuType }
                val iteratorMatch = modern.instructionMatches.first {
                    it.instruction.getReference<com.android.tools.smali.dexlib2.iface.reference.MethodReference>()
                        ?.name == "iterator"
                }
                val rows = iteratorMatch.instruction.registersUsed.first()
                modern.method.addInstructionsAtControlFlowLabel(iteratorMatch.index, """
                    move-object/from16 t0, v$rows
                    move-object/from16 t1, p0
                    iget-object t1, t1, $menuField
                    invoke-static { t0, t1 }, $insert
                    move-result-object v$rows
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
