import org.objectweb.asm.*; import java.nio.file.*;
class Edit {
 public static void main(String[] a)throws Exception{
 var cr=new ClassReader(Files.readAllBytes(Path.of("orig.class")));
 var cw=new ClassWriter(cr,0);
 cr.accept(new ClassVisitor(Opcodes.ASM9,cw){
 public MethodVisitor visitMethod(int access,String name,String desc,String sig,String[] ex){
 var base=super.visitMethod(access,name,desc,sig,ex);
 if(!name.equals("smartDownloadsPatch$lambda$0$0"))return base;
 return new MethodVisitor(Opcodes.ASM9,base){
 public void visitCode(){super.visitCode();super.visitMethodInsn(Opcodes.INVOKESTATIC,"app/morphe/patches/music/interaction/downloads/NativeHook","install","()V",false);}
 };
 }
 },0);
 Files.write(Path.of("SmartDownloadsPatchKt.class"),cw.toByteArray());
 }
}
