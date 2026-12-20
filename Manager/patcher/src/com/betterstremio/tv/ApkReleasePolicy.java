package com.betterstremio.tv;
/** Release naming and URL checks; separate from Android for unit testing. */
public final class ApkReleasePolicy {
    public static final long MAX_APK=300L*1024*1024;
    public static boolean version(String s){return s!=null&&s.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");}
    public static int compare(String a,String b){
        if(!version(a)||!version(b))throw new IllegalArgumentException("Invalid version");
        String[] x=a.split("\\."),y=b.split("\\.");for(int i=0;i<3;i++){int c=Integer.compare(Integer.parseInt(x[i]),Integer.parseInt(y[i]));if(c!=0)return c;}return 0;
    }
    public static String asset(String version,String abi){
        if(!version(version)||!("ARM".equals(abi)||"ARM64".equals(abi)))throw new IllegalArgumentException("Invalid release");
        return "BetterStremio-TV-v"+version+"-"+abi+".apk";
    }
    public static boolean assetHost(String host){return "github.com".equals(host)||"release-assets.githubusercontent.com".equals(host)||"objects.githubusercontent.com".equals(host)||"github-releases.githubusercontent.com".equals(host);}
    public static void validate(String repo,String version,String abi,String url,String digest,long size){
        String expected="https://github.com/"+repo+"/releases/download/tv-v"+version+"/"+asset(version,abi);
        if(!expected.equals(url)||digest==null||!digest.matches("sha256:[0-9a-fA-F]{64}")||size<=0||size>MAX_APK)throw new IllegalArgumentException("APK release metadata is invalid or missing its SHA-256 digest");
    }
}
