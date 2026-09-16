package com.example.matepadbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

public class SendReceiver extends BroadcastReceiver {
    public static final String ACTION_SEND = "com.example.matepadbridge.SEND";
    public static final String ACTION_IGNORE = "com.example.matepadbridge.IGNORE";

    @Override public void onReceive(Context context, Intent intent) {
        String s = intent.getStringExtra("uri");
        if (s == null) return;
        Uri uri = Uri.parse(s);

        if (ACTION_IGNORE.equals(intent.getAction())) return;

        if (ACTION_SEND.equals(intent.getAction())) {
            String type = context.getContentResolver().getType(uri);
            if (type == null) type = "image/*";

            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType(type);
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                    Intent.FLAG_ACTIVITY_NEW_TASK);
            // Let Android resolve the LocalSend target. This avoids depending on
            // undocumented LocalSend Activity class names.
            try {
                context.startActivity(Intent.createChooser(share, "发送到 LocalSend"));
            } catch (Exception e) {
                Intent fallback = new Intent(Intent.ACTION_SEND);
                fallback.setType(type);
                fallback.putExtra(Intent.EXTRA_STREAM, uri);
                fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                        Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
            }
        }
    }
}
