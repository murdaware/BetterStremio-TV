import java.io.*;import java.security.*;import java.security.cert.*;import java.nio.file.*;
class VerifyPack{
 public static void main(String[]a)throws Exception{
  if(a.length!=3)throw new IllegalArgumentException("certificate pack signature");
  PublicKey pk;try(InputStream s=Files.newInputStream(Path.of(a[0]))){pk=CertificateFactory.getInstance("X.509").generateCertificate(s).getPublicKey();}
  Signature v=Signature.getInstance("SHA256withRSA");v.initVerify(pk);
  try(InputStream in=Files.newInputStream(Path.of(a[1]))){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)v.update(b,0,n);}
  if(!v.verify(Files.readAllBytes(Path.of(a[2]))))throw new SecurityException("Signature does not match installed Manager publisher certificate");
  System.out.println("Verified publisher signature");
 }
}
