import java.io.*;import java.security.*;import java.nio.file.*;
class SignPack{
 public static void main(String[]a)throws Exception{if(a.length!=3)throw new IllegalArgumentException("Usage: java SignPack.java keystore pack.zip pack.zip.sig");char[] pw=System.getenv("BS_KEY_PASSWORD").toCharArray();KeyStore ks=KeyStore.getInstance("PKCS12");try(InputStream in=new FileInputStream(a[0])){ks.load(in,pw);}Signature s=Signature.getInstance("SHA256withRSA");s.initSign((PrivateKey)ks.getKey("betterstremio",pw));try(InputStream in=new FileInputStream(a[1])){byte[]b=new byte[65536];int n;while((n=in.read(b))!=-1)s.update(b,0,n);}Files.write(Path.of(a[2]),s.sign());java.util.Arrays.fill(pw,'\0');}
}
