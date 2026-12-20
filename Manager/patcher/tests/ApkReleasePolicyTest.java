package com.betterstremio.tv;
public final class ApkReleasePolicyTest {
 static void ok(boolean value){if(!value)throw new AssertionError();}
 static void reject(Runnable r){try{r.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException expected){}}
 public static void main(String[] args){
   String repo="murdaware/BetterStremio",version="0.5.1",abi="ARM";
   String url="https://github.com/"+repo+"/releases/download/tv-v0.5.1/BetterStremio-TV-v0.5.1-ARM.apk";
   String digest="sha256:"+new String(new char[64]).replace('\0','a');
   ApkReleasePolicy.validate(repo,version,abi,url,digest,100_000_000);
   ok(ApkReleasePolicy.compare("0.5.10","0.5.9")>0);
   ok(ApkReleasePolicy.compare("0.5.0","0.5.0")==0);
   ok(ApkReleasePolicy.asset("0.5.1","ARM64").equals("BetterStremio-TV-v0.5.1-ARM64.apk"));
   reject(()->ApkReleasePolicy.validate(repo,version,abi,url.replace("-ARM.apk","-ARM64.apk"),digest,100));
   reject(()->ApkReleasePolicy.validate(repo,version,abi,url.replace("https://","http://"),digest,100));
   reject(()->ApkReleasePolicy.validate(repo,version,abi,url,"",100));
   reject(()->ApkReleasePolicy.validate(repo,version,abi,url,digest,ApkReleasePolicy.MAX_APK+1));
   reject(()->ApkReleasePolicy.asset("0.5.1-beta",abi));
   ok(!ApkReleasePolicy.assetHost("github.com.evil.example"));
   System.out.println("PASS: version ordering, ABI-specific asset names, pinned HTTPS URL, digest and maximum size; invalid assets rejected");
 }
}
