/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.startpage

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_26_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.util.findInstructionIndicesReversed
import app.morphe.util.indexOfFirstInstructionReversed
import app.morphe.util.indexOfFirstStringInstructionOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/ChangeStartPagePatch;"

val changeStartPagePatch = patch(
    name = "Change start page",
    description = "Adds an option to set which page the app opens in instead of the homepage.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.NAVIGATION.addPreferences(
            ListPreference(
                key = "morphe_change_start_page",
                tag = "app.morphe.extension.shared.settings.preference.SortedListPreference"
            )
        )

        ColdStartUpFingerprint.method.apply {
            val defaultBrowseIdIndex = indexOfFirstStringInstructionOrThrow("FEmusic_home")

            val browseIdIndex = indexOfFirstInstructionReversed(
                defaultBrowseIdIndex,
                fieldAccess(
                    opcode = Opcode.IGET_OBJECT,
                    type = "Ljava/lang/String;"
                )
            )

            if (browseIdIndex >= 0) {
                val browseIdRegister = getInstruction<TwoRegisterInstruction>(browseIdIndex).registerA
                addInstructions(
                    browseIdIndex + 1,
                    """
                        invoke-static { v$browseIdRegister }, $EXTENSION_CLASS->overrideBrowseId(Ljava/lang/String;)Ljava/lang/String;
                        move-result-object v$browseIdRegister
                    """
                )
                if (packageMetadata.versionName == "9.50.51") {
                    // The native fallback loads Home after branching past the stored browse ID.
                    val homeBrowseIdIndex = indexOfFirstStringInstructionOrThrow("FEmusic_home")
                    val homeBrowseIdRegister = getInstruction<OneRegisterInstruction>(homeBrowseIdIndex).registerA
                    addInstructions(
                        homeBrowseIdIndex + 1,
                        """
                            invoke-static { v$homeBrowseIdRegister }, $EXTENSION_CLASS->overrideOfflineMixtapeFallback(Ljava/lang/String;)Ljava/lang/String;
                            move-result-object v$homeBrowseIdRegister
                        """
                    )
                }
            } else {
                findInstructionIndicesReversed(Opcode.RETURN_OBJECT).forEach { returnIndex ->
                    val returnRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA
                    addInstructions(
                        returnIndex,
                        """
                            invoke-static { v$returnRegister }, $EXTENSION_CLASS->overrideBrowseId(Ljava/lang/String;)Ljava/lang/String;
                            move-result-object v$returnRegister
                        """
                    )
                }
            }
        }

        if (is_9_26_or_greater) {
            // On cold start no root tab is active yet, and a library page that is not a
            // Library tab root (Subscriptions) opens outside the Library tab and shows blank.
            OpenInLibraryTabFingerprint.let {
                it.method.apply {
                    val equalsMatch = it.instructionMatches.last()
                    val activeRootTagRegister = equalsMatch.instruction.registersUsed[1]

                    addInstructions(
                        equalsMatch.index,
                        """
                            invoke-static { v$activeRootTagRegister }, $EXTENSION_CLASS->overrideActiveRootTag(Ljava/lang/String;)Ljava/lang/String;
                            move-result-object v$activeRootTagRegister
                        """
                    )
                }
            }
        }

        if (packageMetadata.versionName == "9.50.51") {
            OfflineMixtapePageRequestFingerprint.method.addInstructions(
                0,
                """
                    move-object/from16 v0, p1
                    iget-object v0, v0, Lasvm;->c:Ljava/lang/String;
                    invoke-static { v0 }, $EXTENSION_CLASS->observeOfflineMixtapePageRequest(Ljava/lang/String;)V
                """
            )
            OfflineMixtapePageDataFingerprint.method.addInstructions(
                0,
                """
                    invoke-virtual/range { p1 .. p1 }, Laomg;->getPlaylistId()Ljava/lang/String;
                    move-result-object v0
                    move-object/from16 v1, p2
                    invoke-static { v0, v1 }, $EXTENSION_CLASS->observeOfflineMixtapeData(Ljava/lang/String;Ljava/util/List;)V
                """
            )
        }

        MusicActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->overrideIntentActionOnCreate(Landroid/app/Activity;Landroid/os/Bundle;)V"
        )
    }
}
