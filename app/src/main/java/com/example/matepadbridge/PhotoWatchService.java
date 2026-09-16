package com.example.matepadbridge;

import android.app.*;
import android.content.*;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;

import java.util.HashSet;
import java.util.Set;

public class PhotoWatchService extends Service {
    private static final String CHANNEL = "matepad_bridge";
    private static final int FG_ID = 7001;
    private static final int PHOTO_BASE_ID = 8000;
    private static final String PREF = "state";
    private static final String ENABLED_AT = "enabled_at";
    private static final String SEEN = "seen_uris";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ContentObserver observer;
    private final Set<String> processing = new HashSet<>();
    private int notificationSeq = 0;

    @Override public void onCreate() {
        super.onCreate();
        createChannels();
        startForeground(FG_ID, foregroundNotification());

        observer = new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange, Uri uri) {
                handleMediaChange(uri);
            }
            @Override public void onChange(boolean selfChange, Uri uri, int flags) {
                handleMediaChange(uri);
            }
        };

        getContentResolver().registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer);
    }

    private Notification foregroundNotification() {
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("MatePad Bridge")
                .setContentText("正在等待新照片")
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_DEFAULT));
    }

    private void handleMediaChange(Uri changed) {
        if (!isEnabled()) return;

        Uri item = extractItemUri(changed);
        if (item != null) {
            scheduleInspect(item);
        } else {
            // Fallback only looks at a small recent window.
            handler.removeCallbacksAndMessages("recent_query");
            Message msg = handler.obtainMessage();
            msg.obj = "recent_query";
            handler.postDelayed(this::queryRecentImages, 1000);
        }
    }

    private Uri extractItemUri(Uri u) {
        if (u == null) return null;
        String last = u.getLastPathSegment();
        if (last == null) return null;
        try {
            Long.parseLong(last);
            return u;
        } catch (Exception e) {
            return null;
        }
    }

    private void scheduleInspect(Uri uri) {
        String key = uri.toString();
        if (isSeen(key) || processing.contains(key)) return;
        processing.add(key);

        // Debounce repeated MediaStore callbacks for the same image.
        handler.postDelayed(() -> inspectAfterWrite(uri, 0), 900);
    }

    private void inspectAfterWrite(Uri uri, int attempt) {
        Photo p = readPhoto(uri);
        if (p == null) {
            if (attempt < 6) {
                handler.postDelayed(() -> inspectAfterWrite(uri, attempt + 1), 600);
            } else {
                processing.remove(uri.toString());
            }
            return;
        }

        if (!isCameraImage(p) || !isNewEnough(p) || p.size <= 0) {
            processing.remove(uri.toString());
            return;
        }

        // Wait until MediaStore reports a stable file size.
        long size1 = p.size;
        handler.postDelayed(() -> {
            Photo p2 = readPhoto(uri);
            if (p2 == null) {
                if (attempt < 6) inspectAfterWrite(uri, attempt + 1);
                else processing.remove(uri.toString());
                return;
            }

            if (p2.size != size1) {
                if (attempt < 6) {
                    handler.postDelayed(() -> inspectAfterWrite(uri, attempt + 1), 500);
                } else {
                    processing.remove(uri.toString());
                }
                return;
            }

            if (isSeen(uri.toString())) {
                processing.remove(uri.toString());
                return;
            }

            markSeen(uri.toString());
            processing.remove(uri.toString());
            showPhotoNotification(p2);
        }, 450);
    }

    private void queryRecentImages() {
        if (!isEnabled()) return;

        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] proj = {MediaStore.Images.Media._ID};
        try (Cursor c = getContentResolver().query(
                base, proj, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c == null) return;
            int id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
            int count = 0;
            while (c.moveToNext() && count++ < 12) {
                Uri u = Uri.withAppendedPath(base, c.getString(id));
                scheduleInspect(u);
            }
        } catch (Exception ignored) {}
    }

    private boolean isNewEnough(Photo p) {
        long enabledAt = getSharedPreferences(PREF, MODE_PRIVATE)
                .getLong(ENABLED_AT, Long.MAX_VALUE);
        return p.dateAdded >= enabledAt;
    }

    private boolean isCameraImage(Photo p) {
        String rel = p.relativePath == null ? "" : p.relativePath;
        return rel.equalsIgnoreCase("DCIM/Camera/")
                || rel.equalsIgnoreCase("DCIM/Camera")
                || p.displayName.toLowerCase().startsWith("img_");
    }

    private Photo readPhoto(Uri uri) {
        String[] proj = {
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.MIME_TYPE
        };
        try (Cursor c = getContentResolver().query(uri, proj, null, null, null)) {
            if (c == null || !c.moveToFirst()) return null;
            Photo p = new Photo();
            p.uri = uri;
            p.displayName = safe(c, MediaStore.Images.Media.DISPLAY_NAME);
            p.size = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE));
            p.dateAdded = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED));
            p.relativePath = safe(c, MediaStore.Images.Media.RELATIVE_PATH);
            p.mime = safe(c, MediaStore.Images.Media.MIME_TYPE);
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    private String safe(Cursor c, String col) {
        int i = c.getColumnIndex(col);
        return i >= 0 && !c.isNull(i) ? c.getString(i) : "";
    }

    private void showPhotoNotification(Photo p) {
        int id = PHOTO_BASE_ID + (notificationSeq++ % 1000);

        Intent open = new Intent(this, MainActivity.class);
        open.putExtra("photo_uri", p.uri.toString());
        open.putExtra("photo_name", p.displayName);
        PendingIntent openPi = PendingIntent.getActivity(
                this, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent send = new Intent(this, SendReceiver.class);
        send.setAction(SendReceiver.ACTION_SEND);
        send.putExtra("uri", p.uri.toString());
        PendingIntent sendPi = PendingIntent.getBroadcast(
                this, id + 10000, send,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent ignore = new Intent(this, SendReceiver.class);
        ignore.setAction(SendReceiver.ACTION_IGNORE);
        ignore.putExtra("uri", p.uri.toString());
        PendingIntent ignorePi = PendingIntent.getBroadcast(
                this, id + 20000, ignore,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("📷 发送到 MatePad？")
                .setContentText(p.displayName)
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .addAction(new Notification.Action.Builder(
                        null, "立即发送", sendPi).build())
                .addAction(new Notification.Action.Builder(
                        null, "不发送", ignorePi).build())
                .build();

        getSystemService(NotificationManager.class).notify(id, n);
    }

    private boolean isSeen(String uri) {
        return getSharedPreferences(PREF, MODE_PRIVATE)
                .getStringSet(SEEN, new HashSet<>()).contains(uri);
    }

    private void markSeen(String uri) {
        Set<String> old = getSharedPreferences(PREF, MODE_PRIVATE)
                .getStringSet(SEEN, new HashSet<>());
        Set<String> copy = new HashSet<>(old);
        copy.add(uri);

        // Keep a bounded history so preferences cannot grow indefinitely.
        if (copy.size() > 1000) {
            copy = new HashSet<>();
            copy.add(uri);
        }

        getSharedPreferences(PREF, MODE_PRIVATE)
                .edit().putStringSet(SEEN, copy).apply();
    }

    public static void enable(Context c) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("enabled", true)
                .putLong(ENABLED_AT, System.currentTimeMillis() / 1000L)
                .apply();

        Intent i = new Intent(c, PhotoWatchService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void disable(Context c) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", false).apply();
        c.stopService(new Intent(c, PhotoWatchService.class));
    }

    private boolean isEnabled() {
        return getSharedPreferences(PREF, MODE_PRIVATE)
                .getBoolean("enabled", false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (observer != null) getContentResolver().unregisterContentObserver(observer);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    static class Photo {
        Uri uri; String displayName, relativePath, mime; long size, dateAdded;
    }
}
