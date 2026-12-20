package com.betterstremio.manager;
import android.content.*;
public final class InstallReceiver extends BroadcastReceiver {
 @Override public void onReceive(Context c,Intent i){if(i!=null&&"com.betterstremio.manager.INSTALL".equals(i.getAction()))MainActivity.result(c,i);}
}
