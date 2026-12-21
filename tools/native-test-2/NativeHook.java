package app.morphe.patches.music.interaction.downloads;
import app.morphe.patcher.patch.PatchFunctionsKt;
import app.morphe.patcher.extensions.InstructionExtensions;
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod;
import app.morphe.patcher.util.smali.ExternalLabel;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
public final class NativeHook {
 private static final String EXT="Lapp/morphe/extension/music/patches/";
 private static MutableMethod method(String cls,String name,String params) {
  for(Object obj:PatchFunctionsKt.mutableClassDefByOrNull(cls).getMethods()){
   MutableMethod m=(MutableMethod)obj;
   if(name.equals(m.getName()) && params.equals(m.getParameterTypes().toString())) return m;
  }
  throw new IllegalStateException(cls+name);
 }
 private static void integrate(){
  var edit=InstructionExtensions.INSTANCE;
  var end=new ExternalLabel[0];
  String reg=EXT+"HistoryNative;->register(Ljava/lang/Object;Ljava/lang/Object;)V";
  edit.addInstructions(method("Lhqo;","e","[Laacg;, Lamcu;, Lahah;]"),0,"invoke-static {p1,p2}, "+reg,end);
  edit.addInstructions(method("Lhmt;","g","[Laayh;, Ljava/lang/String;, Lamcu;, Lahah;]"),0,"invoke-static {p2,p3}, "+reg,end);
  var send=method("Lhfz;","jx","[Ljava/lang/Object;]");
  var code=send.getImplementation().getInstructions();
  int calls=0;
  for(int i=code.size()-4;i>=0;i--){
   if(code.get(i) instanceof ReferenceInstruction &&
       ((ReferenceInstruction)code.get(i)).getReference().toString().equals("Lhlr;->l(Laoxs;Laozv;)Laoxf;") &&
       ((ReferenceInstruction)code.get(i+2)).getReference().toString().equals("Laavm;->a(Laoxf;)Lavzl;")){
    if(!code.get(i+9).getOpcode().name().equals("MOVE_EXCEPTION") ||
       !((ReferenceInstruction)code.get(i+7)).getReference().toString().startsWith("Lawbl;->c("))
        throw new IllegalStateException("Unknown native save block");
    edit.addInstructions(send,i+10,"invoke-static {v4}, "+EXT+"HistoryNative;->saveFailed(Ljava/lang/Object;)V",end);
    edit.addInstructions(send,i+8,"invoke-static {v4}, "+EXT+"HistoryNative;->submitted(Ljava/lang/Object;)V",end);
    calls++;
   }
  }
  if(calls!=2) throw new IllegalStateException("Unexpected smart singles dispatch count");
  var accept=method("Lhmq;","accept","[Ljava/lang/Object;]");
  var ins=accept.getImplementation().getInstructions();
  int count=0;
  for(int i=ins.size()-2;i>=0;i--){
   if(ins.get(i) instanceof ReferenceInstruction && ((ReferenceInstruction)ins.get(i)).getReference().toString().equals("Lamcw;->b:Laiyh;")
       && ((ReferenceInstruction)ins.get(i+1)).getReference().toString().contains("->stream(Ljava/util/Collection;)")){
    edit.addInstructions(accept,i+1,"invoke-static {v4,v1}, "+EXT+"HistoryNative;->match(Ljava/lang/Object;Ljava/util/Collection;)V",end);
    count++;
   }
  }
  if(count!=2) throw new IllegalStateException("Expected two native singles consumers: "+count);
 }
 public static void install(){
  if (!"9.50.51".equals(PatchFunctionsKt.getPackageMetadata().getVersionName())) return;
  var prefs=PatchFunctionsKt.mutableClassDefByOrNull("Lhmi;");
  boolean installed=false;
  if(prefs!=null) for(Object item:prefs.getMethods()){
   MutableMethod m=(MutableMethod)item;
   if(m.getName().equals("<init>") && m.getParameterTypes().toString().equals("[Landroid/content/SharedPreferences;, Ljll;, Landroid/content/Context;, Ltmi;, Laach;, Ljava/util/concurrent/Executor;]")){
    InstructionExtensions.INSTANCE.addInstructions(m,1,
      "invoke-static {p5}, Lapp/morphe/extension/music/patches/HistoryCheck;->accounts(Ljava/lang/Object;)V\ninvoke-static {p2,p3}, "+EXT+"HistorySync;->start(Landroid/content/SharedPreferences;Landroid/content/Context;)V",new ExternalLabel[0]);
    installed=true;
   }
  }
  if(!installed) throw new IllegalStateException("Missing account-scoped offline preferences");
  integrate();
  InstructionExtensions.INSTANCE.addInstructions(
    method("Lhlk;","e","[Ljava/lang/String;, Laozy;, Lxjm;, Laovj;]"),0,
    "invoke-static {p1,p2}, "+EXT+"HistoryManual;->nativeSave(Ljava/lang/String;Ljava/lang/Object;)V",
    new ExternalLabel[0]);
  try (var manifest=PatchFunctionsKt.resourceXml("AndroidManifest.xml",true,null)) {
   manifest.elements("application").iterator().next().appendChild("service", service -> {
    service.setAttribute("android:name","app.morphe.extension.music.patches.smartdownloads.PrivateTrackJob");
    service.setAttribute("android:permission","android.permission.BIND_JOB_SERVICE");
    service.setAttribute("android:exported","true");
    return kotlin.Unit.INSTANCE;
   });
  } catch (Exception failure) {
   throw new IllegalStateException("Could not add the private download job service",failure);
  }
 }
}
