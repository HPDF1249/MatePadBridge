package com.example.matepadbridge;

import android.content.*;
import android.net.Uri;

public class SendReceiver extends BroadcastReceiver {
    public static final String ACTION_SEND = "com.example.matepadbridge.SEND";
    public static final String ACTION_IGNORE = "com.example.matepadbridge.IGNORE";

    @Override public void onReceive(Context context, Intent intent) {
        String s = intent.getStringExtra("uri");
        if (s == null) return;

        Uri uri = Uri.parse(s);

        if (ACTION_IGNORE.equals(intent.getAction())) {
            return;
        }

        if (!ACTION_SEND.equals(intent.getAction())) return;

        String type = context.getContentResolver().getType(uri);
        if (type == null) type = "image/*";

        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType(type);
        share.putExtra(Intent.EXTRA_STREAM, uri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                Intent.FLAG_ACTIVITY_NEW_TASK);

        // Explicit LocalSend target first.
        share.setPackage("org.localsend.localsend_app");

        try {
            context.grantUriPermission(
                    "org.localsend.localsend_app",
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(share);
        } catch (Exception e) {
            // Fall back to the normal Android chooser if LocalSend is unavailable.
            Intent chooser = new Intent(Intent.ACTION_SEND);
            chooser.setType(type);
            chooser.putExtra(Intent.EXTRA_STREAM, uri);
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                    Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(Intent.createChooser(chooser, "发送照片"));
        }
    }
}
