import org.jf.dexlib2.*;import org.jf.dexlib2.iface.*;import org.jf.dexlib2.writer.pool.*;import java.io.*;import java.util.*;
class Combine{
public static void main(String[] a)throws Exception{
var o=Opcodes.forApi(Integer.parseInt(a[0]));var types=new TreeMap<String,ClassDef>();var pool=new DexPool(o);
for(int i=2;i<a.length;i++)for(var c:DexFileFactory.loadDexFile(a[i],o).getClasses()) types.put(c.getType(),c);
for(var c:types.values())pool.internClass(c);
pool.writeTo(new org.jf.dexlib2.writer.io.FileDataStore(new File(a[1])));
System.out.println(a[1]+" "+types.size());
}}
