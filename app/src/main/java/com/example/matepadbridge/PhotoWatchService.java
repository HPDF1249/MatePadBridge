package com.example.matepadbridge;

import android.app.*;
import android.content.*;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;

import java.util.*;
import java.util.concurrent.*;

public class PhotoWatchService extends Service {
    public static final String ACTION_SEND_NOW = "com.example.matepadbridge.SEND_NOW";
    public static final String ACTION_SEND_LATER = "com.example.matepadbridge.SEND_LATER";
    public static final String ACTION_IGNORE = "com.example.matepadbridge.IGNORE";

    private static final String CHANNEL = "matepad_bridge";
    private static final int FG_ID = 7001;
    private static final int PHOTO_BASE_ID = 8000;
    private static final String PREF = "state";
    private static final String ENABLED_AT = "enabled_at";
    private static final String SEEN = "seen_uris";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Set<String> processing = Collections.synchronizedSet(new HashSet<>());
    private ContentObserver observer;
    private QueueDb queue;
    private int notificationSeq = 0;

    private final Runnable retryRunnable = new Runnable() {
        @Override public void run() {
            if (isEnabled()) retryQueueAsync();
            handler.postDelayed(this, 20000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        queue = new QueueDb(this);
        createChannels();
        startForeground(FG_ID, foregroundNotification("正在等待新照片"));
        observer = new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange, Uri uri) { handleMediaChange(uri); }
            @Override public void onChange(boolean selfChange, Uri uri, int flags) { handleMediaChange(uri); }
        };
        getContentResolver().registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer);
        handler.postDelayed(retryRunnable, 3000);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            Uri uri = intent.getStringExtra("uri") == null ? null : Uri.parse(intent.getStringExtra("uri"));
            String name = intent.getStringExtra("name");
            String mime = intent.getStringExtra("mime");
            int notificationId = intent.getIntExtra("notification_id", -1);

            switch (intent.getAction()) {
                case ACTION_SEND_NOW:
                    if (notificationId >= 0) getSystemService(NotificationManager.class).cancel(notificationId);
                    if (uri != null) {
                        queue.add(uri, name, mime, "pending");
                        sendOneAsync(uri, name, mime, true);
                    }
                    break;
                case ACTION_SEND_LATER:
                    if (notificationId >= 0) getSystemService(NotificationManager.class).cancel(notificationId);
                    if (uri != null) queue.add(uri, name, mime, "pending");
                    updateForeground();
                    break;
                case ACTION_IGNORE:
                    if (notificationId >= 0) getSystemService(NotificationManager.class).cancel(notificationId);
                    if (uri != null) queue.remove(uri);
                    updateForeground();
                    break;
            }
        }
        return START_STICKY;
    }

    private void handleMediaChange(Uri changed) {
        if (!isEnabled()) return;
        Uri item = extractItemUri(changed);
        if (item != null) scheduleInspect(item);
        else handler.postDelayed(this::queryRecentImages, 900);
    }

    private Uri extractItemUri(Uri u) {
        if (u == null) return null;
        try { Long.parseLong(u.getLastPathSegment()); return u; }
        catch (Exception e) { return null; }
    }

    private void scheduleInspect(Uri uri) {
        String key = uri.toString();
        if (isSeen(key) || !processing.add(key)) return;
        handler.postDelayed(() -> inspectAfterWrite(uri, 0), 800);
    }

    private void inspectAfterWrite(Uri uri, int attempt) {
        Photo p = readPhoto(uri);
        if (p == null || p.size <= 0) {
            if (attempt < 6) handler.postDelayed(() -> inspectAfterWrite(uri, attempt+1), 600);
            else processing.remove(uri.toString());
            return;
        }
        if (!isCameraImage(p) || !isNewEnough(p)) {
            processing.remove(uri.toString());
            return;
        }
        long first = p.size;
        handler.postDelayed(() -> {
            Photo p2 = readPhoto(uri);
            if (p2 == null || p2.size != first) {
                if (attempt < 6) inspectAfterWrite(uri, attempt+1);
                else processing.remove(uri.toString());
                return;
            }
            if (!isSeen(uri.toString())) {
                markSeen(uri.toString());
                showPhotoNotification(p2);
            }
            processing.remove(uri.toString());
        }, 500);
    }

    private void queryRecentImages() {
        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] proj = {MediaStore.Images.Media._ID};
        try (Cursor c = getContentResolver().query(
                base, proj, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c == null) return;
            int id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
            int count = 0;
            while (c.moveToNext() && count++ < 12) {
                scheduleInspect(Uri.withAppendedPath(base, c.getString(id)));
            }
        } catch (Exception ignored) {}
    }

    private void showPhotoNotification(Photo p) {
        final int id = PHOTO_BASE_ID + (notificationSeq++ % 1000);
        LocalSendClient.Peer peer = loadTarget();
        boolean targetSet = peer != null;

        Intent send = actionIntent(ACTION_SEND_NOW, p, id);
        Intent later = actionIntent(ACTION_SEND_LATER, p, id);
        Intent ignore = actionIntent(ACTION_IGNORE, p, id);

        PendingIntent sendPi = PendingIntent.getService(this, id + 10000, send,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent laterPi = PendingIntent.getService(this, id + 20000, later,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent ignorePi = PendingIntent.getService(this, id + 30000, ignore,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("📷 发送到 MatePad？")
                .setContentText(p.displayName + (targetSet ? "" : " · 尚未设置目标"))
                .setAutoCancel(false)
                .addAction(new Notification.Action.Builder(null, "立即发送", sendPi).build())
                .addAction(new Notification.Action.Builder(null, "稍后发送", laterPi).build())
                .addAction(new Notification.Action.Builder(null, "不发送", ignorePi).build());

        getSystemService(NotificationManager.class).notify(id, b.build());
    }

    private Intent actionIntent(String action, Photo p, int id) {
        Intent i = new Intent(this, PhotoWatchService.class);
        i.setAction(action);
        i.putExtra("uri", p.uri.toString());
        i.putExtra("name", p.displayName);
        i.putExtra("mime", p.mime);
        i.putExtra("notification_id", id);
        return i;
    }

    private void sendOneAsync(Uri uri, String name, String mime, boolean userInitiated) {
        network.execute(() -> {
            LocalSendClient.Peer peer = loadTarget();
            if (peer == null) {
                showResult("🔴 未设置 MatePad", "照片已加入待发送队列");
                updateForeground();
                return;
            }
            LocalSendClient client = new LocalSendClient(this);
            if (!client.isReachable(peer)) {
                // Try rediscovering the saved fingerprint; IP may have changed.
                List<LocalSendClient.Peer> peers = client.discover(3500);
                for (LocalSendClient.Peer p : peers) {
                    if (peer.fingerprint != null && peer.fingerprint.equals(p.fingerprint)) {
                        saveTarget(p);
                        peer = p;
                        break;
                    }
                }
            }
            if (!client.isReachable(peer)) {
                showResult("🔴 MatePad 当前不可达", "照片已加入待发送队列");
                updateForeground();
                return;
            }

            final String title = name == null ? "正在发送…" : "正在发送 " + name;
            final LocalSendClient.Peer target = peer;
            try {
                client.send(target, uri, name == null ? "photo.jpg" : name,
                        mime == null ? "image/jpeg" : mime,
                        pct -> showProgress(title, pct));
                queue.remove(uri);
                showResult("✓ 已发送到 " + target.alias, name == null ? "照片发送完成" : name);
            } catch (Exception e) {
                queue.setState(uri, "pending");
                showResult("发送未完成，已保留队列", friendlyError(e));
            }
            updateForeground();
        });
    }

    private void retryQueueAsync() {
        if (!isEnabled() || queue.pendingCount() == 0) {
            updateForeground();
            return;
        }
        network.execute(() -> {
            List<QueueDb.Item> items = queue.pending();
            if (items.isEmpty()) return;
            LocalSendClient.Peer peer = loadTarget();
            if (peer == null) { updateForeground(); return; }
            LocalSendClient client = new LocalSendClient(this);

            if (!client.isReachable(peer)) {
                List<LocalSendClient.Peer> peers = client.discover(3000);
                for (LocalSendClient.Peer p : peers) {
                    if (peer.fingerprint.equals(p.fingerprint)) {
                        saveTarget(p); peer = p; break;
                    }
                }
            }
            if (!client.isReachable(peer)) { updateForeground(); return; }

            for (QueueDb.Item item : items) {
                try {
                    LocalSendClient.Peer finalPeer = peer;
                    client.send(finalPeer, item.uri, item.name, item.mime,
                            pct -> showProgress("正在发送队列 " + item.name, pct));
                    queue.remove(item.uri);
                } catch (Exception e) {
                    break;
                }
            }
            updateForeground();
        });
    }

    private void showProgress(String text, int pct) {
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle(text)
                .setContentText(pct + "%")
                .setProgress(100, pct, false)
                .setOngoing(true).build();
        getSystemService(NotificationManager.class).notify(FG_ID, n);
    }

    private void showResult(String title, String text) {
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true).build();
        getSystemService(NotificationManager.class)
                .notify((int)(System.currentTimeMillis() % 100000) + 20000, n);
    }

    private String friendlyError(Exception e) {
        String s = e.getMessage();
        if (s == null || s.isEmpty()) return "稍后会自动重试";
        if (s.contains("401")) return "MatePad LocalSend 要求 PIN；当前版本尚未加入 PIN 输入";
        if (s.contains("403")) return "MatePad 拒绝了本次发送";
        if (s.contains("409")) return "MatePad 当前正在处理另一项传输";
        return s;
    }

    private Notification foregroundNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("📷 MatePad 投递 · ON")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(pi).build();
    }

    private void updateForeground() {
        int n = queue.pendingCount();
        LocalSendClient.Peer p = loadTarget();
        String text = n == 0 ? "待发送 0 张" : "待发送 " + n + " 张";
        if (p == null) text += " · 未设置目标";
        getSystemService(NotificationManager.class)
                .notify(FG_ID, foregroundNotification(text));
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, "MatePad 投递", NotificationManager.IMPORTANCE_DEFAULT));
    }

    private LocalSendClient.Peer loadTarget() {
        SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        String fp = sp.getString("target_fp", "");
        if (fp.isEmpty()) return null;
        LocalSendClient.Peer p = new LocalSendClient.Peer();
        p.alias = sp.getString("target_alias", "MatePad");
        p.model = sp.getString("target_model", "");
        p.fingerprint = fp;
        p.protocol = sp.getString("target_protocol", "https");
        p.ip = sp.getString("target_ip", "");
        p.port = sp.getInt("target_port", LocalSendClient.PORT);
        return p;
    }

    private void saveTarget(LocalSendClient.Peer p) {
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                .putString("target_alias", p.alias)
                .putString("target_model", p.model == null ? "" : p.model)
                .putString("target_fp", p.fingerprint)
                .putString("target_protocol", p.protocol)
                .putString("target_ip", p.ip)
                .putInt("target_port", p.port).apply();
    }

    private boolean isNewEnough(Photo p) {
        long enabledAt = getSharedPreferences(PREF, MODE_PRIVATE)
                .getLong(ENABLED_AT, Long.MAX_VALUE);
        return p.dateAdded >= enabledAt;
    }

    private boolean isCameraImage(Photo p) {
        String rel = p.relativePath == null ? "" : p.relativePath;
        return rel.equalsIgnoreCase("DCIM/Camera/") ||
                rel.equalsIgnoreCase("DCIM/Camera") ||
                p.displayName.toLowerCase(Locale.ROOT).startsWith("img_");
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
        } catch (Exception e) { return null; }
    }

    private String safe(Cursor c, String col) {
        int i = c.getColumnIndex(col);
        return i >= 0 && !c.isNull(i) ? c.getString(i) : "";
    }

    private boolean isSeen(String uri) {
        return getSharedPreferences(PREF, MODE_PRIVATE)
                .getStringSet(SEEN, Collections.emptySet()).contains(uri);
    }

    private void markSeen(String uri) {
        Set<String> old = getSharedPreferences(PREF, MODE_PRIVATE)
                .getStringSet(SEEN, Collections.emptySet());
        Set<String> copy = new HashSet<>(old);
        if (copy.size() > 1000) copy.clear();
        copy.add(uri);
        getSharedPreferences(PREF, MODE_PRIVATE)
                .edit().putStringSet(SEEN, copy).apply();
    }

    public static void enable(Context c) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", true)
                .putLong(ENABLED_AT, System.currentTimeMillis()/1000L).apply();
        Intent i = new Intent(c, PhotoWatchService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void disable(Context c) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", false).apply();
        c.stopService(new Intent(c, PhotoWatchService.class));
    }

    private boolean isEnabled() {
        return getSharedPreferences(PREF, MODE_PRIVATE).getBoolean("enabled", false);
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(retryRunnable);
        if (observer != null) getContentResolver().unregisterContentObserver(observer);
        network.shutdownNow();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }

    static class Photo {
        Uri uri; String displayName, relativePath, mime; long size, dateAdded;
    }
}
