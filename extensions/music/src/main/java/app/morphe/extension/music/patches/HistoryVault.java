package app.morphe.extension.music.patches;

import java.io.*;
import java.security.KeyStore;
import java.security.spec.AlgorithmParameterSpec;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;

/** One app-private, authenticated, replace-only snapshot. No page cursors or account IDs. */
final class HistoryVault {
    private static final String ALIAS="morphe.sd2.profile.v1";
    private static final int MAX=512*1024;
    private final File file;
    HistoryVault(File folder) { file=new File(folder,"sd2-v1.bin"); }

    private static SecretKey key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey)ks.getKey(ALIAS,null);
        Class<?> type=Class.forName("android.security.keystore.KeyGenParameterSpec$Builder");
        Object b=type.getConstructor(String.class,int.class).newInstance(ALIAS,3);
        type.getMethod("setBlockModes",String[].class).invoke(b,(Object)new String[]{"GCM"});
        type.getMethod("setEncryptionPaddings",String[].class).invoke(b,(Object)new String[]{"NoPadding"});
        KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
        gen.init((AlgorithmParameterSpec)type.getMethod("build").invoke(b));
        return gen.generateKey();
    }

    static byte[] seal(SecretKey key,String account,HistoryProfile profile) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        profile.write(new DataOutputStream(out));
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key);
        cipher.updateAAD(account.getBytes(StandardCharsets.UTF_8));
        byte[] encrypted=cipher.doFinal(out.toByteArray());
        out.reset();
        if (cipher.getIV().length!=12 || encrypted.length+12>MAX) throw new IOException();
        out.write(cipher.getIV());
        out.write(encrypted);
        return out.toByteArray();
    }

    static HistoryProfile open(SecretKey key,String account,byte[] data) throws Exception {
        if (data.length<28 || data.length>MAX) throw new IOException();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,data,0,12));
        cipher.updateAAD(account.getBytes(StandardCharsets.UTF_8));
        return HistoryProfile.read(new DataInputStream(new ByteArrayInputStream(cipher.doFinal(data,12,data.length-12))));
    }

    HistoryProfile load(String account) throws Exception {
        if (!file.exists()) return null;
        if (file.length()>MAX) { erase(); return null; }
        byte[] data=new byte[(int)file.length()];
        try (DataInputStream in=new DataInputStream(new FileInputStream(file))) { in.readFully(data); }
        try { return open(key(),account,data); }
        catch (AEADBadTagException | IOException wrongAccountOrCorrupt) { erase(); return null; }
    }

    void save(String account,HistoryProfile profile) throws Exception {
        byte[] data=seal(key(),account,profile);
        File tmp=new File(file.getPath()+".next");
        try (FileOutputStream out=new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(file)) throw new IOException();
    }

    void erase() throws IOException {
        for (File part:new File[]{file,new File(file.getPath()+".next")})
            if (part.exists() && !part.delete()) throw new IOException();
    }
}
