package app.morphe.patches.music.interaction.downloads;
import app.morphe.patcher.patch.PatchFunctionsKt;
import app.morphe.patcher.extensions.InstructionExtensions;
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod;
import app.morphe.patcher.util.smali.ExternalLabel;
public final class NativeHook {
 public static void install(){
  if (!"9.50.51".equals(PatchFunctionsKt.getPackageMetadata().getVersionName())) return;
  var prefs=PatchFunctionsKt.mutableClassDefByOrNull("Lhmi;");
  boolean installed=false;
  if(prefs!=null) for(Object item:prefs.getMethods()){
   MutableMethod m=(MutableMethod)item;
   if(m.getName().equals("<init>") && m.getParameterTypes().toString().equals("[Landroid/content/SharedPreferences;, Ljll;, Landroid/content/Context;, Ltmi;, Laach;, Ljava/util/concurrent/Executor;]")){
    InstructionExtensions.INSTANCE.addInstructions(m,1,
      "invoke-static {p5}, Lapp/morphe/extension/music/patches/HistoryCheck;->accounts(Ljava/lang/Object;)V",new ExternalLabel[0]);
    installed=true;
   }
  }
  if(!installed) throw new IllegalStateException("Missing account-scoped offline preferences");
  var cls=PatchFunctionsKt.mutableClassDefByOrNull("Lhmt;");
  if(cls!=null) for(Object item:cls.getMethods()){
   MutableMethod m=(MutableMethod)item;
   if(m.getName().equals("d") && m.getReturnType().equals("I") && m.getParameterTypes().toString().equals("[Z, Ljava/lang/String;, Laayh;]")){
    InstructionExtensions.INSTANCE.addInstructions(m,0,
     "iget-object v0, p0, Lhmt;->b:Landroid/content/Context;\n"+
     "invoke-static {v0}, Lapp/morphe/extension/music/patches/smartdownloads/NativeConditions;->allow(Landroid/content/Context;)Z\n"+
     "move-result v0\nif-nez v0, :allowed\nconst/4 v0, 0x1\nreturn v0\n:allowed\nnop",new ExternalLabel[0]);
    return;
   }
  }
  throw new IllegalStateException("9.50.51 auto-offline controller not found");
 }
}
