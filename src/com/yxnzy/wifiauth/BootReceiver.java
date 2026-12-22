package com.yxnzy.wifiauth;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

/** 开机自启：若用户开启过「后台守护」，开机后自动拉起守护服务 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        SharedPreferences sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        if (!sp.getBoolean("guard", false)) return;
        try {
            Intent s = new Intent(ctx, AuthService.class);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(s);
            } else {
                ctx.startService(s);
            }
        } catch (Throwable t) {
            Log.w("YXNZY", "boot start failed: " + t);
        }
    }
}
