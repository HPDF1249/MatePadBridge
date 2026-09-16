package com.example.matepadbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        boolean enabled = context.getSharedPreferences("state", Context.MODE_PRIVATE)
                .getBoolean("enabled", false);
        if (!enabled) return;
        Intent i = new Intent(context, PhotoWatchService.class);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
        else context.startService(i);
    }
}
