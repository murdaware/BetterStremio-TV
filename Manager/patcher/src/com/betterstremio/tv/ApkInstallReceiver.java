package com.betterstremio.tv;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
/** Explicit, non-exported target for PackageInstaller's result PendingIntent. */
public final class ApkInstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent){ApkUpdate.result(context,intent);}
}
