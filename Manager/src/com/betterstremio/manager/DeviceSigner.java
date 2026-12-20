package com.betterstremio.manager;
import android.security.keystore.KeyGenParameterSpec;import android.security.keystore.KeyProperties;
import java.io.*;import java.security.*;import java.security.cert.X509Certificate;import java.util.*;import javax.security.auth.x500.X500Principal;
import com.android.apksig.ApkSigner;import com.android.apksig.ApkVerifier;

final class DeviceSigner {
 static final String ALIAS="betterstremio-clone";
 static KeyStore store(boolean existingClone)throws Exception{
  KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
  if(!ks.containsAlias(ALIAS)){
   if(existingClone)throw new IOException("The clone signing key is missing. Keep the original Manager installed; do not uninstall your existing apps.");
   KeyPairGenerator gen=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA,"AndroidKeyStore");
   gen.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
    .setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA512)
    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,KeyProperties.SIGNATURE_PADDING_RSA_PSS)
    .setCertificateSubject(new X500Principal("CN=BetterStremio Local TV Build"))
    .setCertificateNotAfter(new Date(4102444800000L)).build());gen.generateKeyPair();ks.load(null);
  }return ks;
 }
 static void sign(File unsigned,File signed,boolean existingClone)throws Exception{
  KeyStore ks=store(existingClone);PrivateKey key=(PrivateKey)ks.getKey(ALIAS,null);X509Certificate cert=(X509Certificate)ks.getCertificate(ALIAS);
  ApkSigner.SignerConfig config=new ApkSigner.SignerConfig.Builder("BetterStremio",key,Collections.singletonList(cert)).build();
  new ApkSigner.Builder(Collections.singletonList(config)).setInputApk(unsigned).setOutputApk(signed)
   .setMinSdkVersion(24).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(false).setV4SigningEnabled(false).build().sign();
  ApkVerifier.Result result=new ApkVerifier.Builder(signed).setMinCheckedPlatformVersion(24).build().verify();
  if(!result.isVerified()||result.getSignerCertificates().size()!=1||!Arrays.equals(cert.getEncoded(),result.getSignerCertificates().get(0).getEncoded()))throw new IOException("Signed APK verification failed");
 }
}
