/* Copyright 2026 Morphe. See NOTICE for GPLv3 Section 7 terms. */
package app.morphe.patches.music.misc.songreplacement

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

/** Fix the bundled logger without changing the external library or its public logging API. */
internal fun hookLoggingCost() {
    val type = "Lapp/morphe/extension/shared/Logger;"
    val owner = mutableClassDefBy(type)
    val append = owner.methods.single { it.name == "appendToLogBuffer" }
    val clear = owner.methods.single { it.name == "clearLogBufferData" }
    check(listOf(append,clear).all { method -> method.implementation!!.instructions.any { it.opcode == com.android.tools.smali.dexlib2.Opcode.MONITOR_ENTER } })
    val flags = AccessFlags.PRIVATE.value or AccessFlags.STATIC.value
    val count = ImmutableField(type,"patch_logEntries","I",flags,null,null,null).toMutable()
    owner.fields.add(count)
    owner.staticFields.add(count)
    fun helper(name: String, params: List<String>, result: String, body: String) = owner.addMethod(
        name=name,accessFlags=listOf(AccessFlags.PRIVATE,AccessFlags.STATIC),
        parameters=params,returnType=result,smali=body)
    val add = helper("patch_logAdd",listOf("Ljava/util/Deque;","Ljava/lang/Object;"),"V","""
        invoke-interface {p0,p1}, Ljava/util/Deque;->addLast(Ljava/lang/Object;)V
        sget v0, $count
        add-int/lit8 v0, v0, 0x1
        sput v0, $count
        return-void
    """)
    fun remove(name: String, operation: String) = helper(name,listOf("Ljava/util/Deque;"),"Ljava/lang/Object;","""
        invoke-interface {p0}, Ljava/util/Deque;->$operation()Ljava/lang/Object;
        move-result-object v0
        if-eqz v0, :empty
        sget v1, $count
        add-int/lit8 v1, v1, -0x1
        sput v1, $count
        :empty
        return-object v0
    """)
    val first = remove("patch_logPollFirst","pollFirst")
    val last = remove("patch_logPollLast","pollLast")
    val size = helper("patch_logSize",listOf("Ljava/util/Deque;"),"I","sget v0, $count\nreturn v0")
    val reset = helper("patch_logClear",listOf("Ljava/util/Collection;"),"V","""
        invoke-interface {p0}, Ljava/util/Collection;->clear()V
        const/4 v0, 0x0
        sput v0, $count
        invoke-static {}, Lapp/morphe/extension/shared/patches/DebugLogBudget;->reset()V
        return-void
    """)
    val replacements = mapOf("addLast" to add,"pollFirst" to first,"pollLast" to last,"size" to size,"clear" to reset)
    var changes=0
    for (method in listOf(append,clear)) {
        method.implementation!!.instructions.toList().forEachIndexed { index,instruction ->
            val ref=instruction.getReference<MethodReference>()
            if (ref?.definingClass == "Ljava/util/Deque;" || ref?.definingClass == "Ljava/util/Collection;" && ref.name == "clear") {
                val replacement=replacements[ref.name] ?: return@forEachIndexed
                val registers=instruction.registersUsed.joinToString { "v$it" }
                method.replaceInstruction(index,"invoke-static {$registers}, $replacement")
                changes++
            }
        }
    }
    check(changes==6) { "Unexpected bundled log buffer operations: $changes" }
    val level="Lapp/morphe/extension/shared/Logger\$LogLevel;"
    val stack=helper("patch_logStack",listOf(level,"Z"),"Z","""
        if-eqz p1, :no
        sget-object v0, $level->DEBUG:$level
        if-eq p0, v0, :debug
        sget-object v0, $level->VERBOSE:$level
        if-ne p0, v0, :yes
        :debug
        invoke-static {}, Landroid/os/SystemClock;->uptimeMillis()J
        move-result-wide v0
        invoke-static {v0,v1}, Lapp/morphe/extension/shared/patches/DebugLogBudget;->stack(J)Z
        move-result v0
        return v0
        :yes
        const/4 v0, 0x1
        return v0
        :no
        const/4 v0, 0x0
        return v0
    """)
    val log=owner.methods.single { it.name=="logInternal" }
    check(log.parameterTypes.map { it.toString() }==listOf(level,"Lapp/morphe/extension/shared/Logger\$LogMessage;","Ljava/lang/Throwable;","Z","Z"))
    log.addInstructions(0,"invoke-static {p0,p3}, $stack\nmove-result p3")
}
