package com.example.matepadbridge;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.Gravity;
import android.widget.*;

import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final int REQ = 1001;
    private LinearLayout root;
    private TextView status, target;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        buildUi();
        requestPermissionsIfNeeded();
        refresh();
    }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 56, 48, 48);

        TextView title = new TextView(this);
        title.setText("MatePad Bridge");
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setTextSize(17);
        status.setPadding(0, 26, 0, 10);
        root.addView(status);

        target = new TextView(this);
        target.setTextSize(15);
        target.setPadding(0, 8, 0, 24);
        root.addView(target);

        Button search = new Button(this);
        search.setText("搜索并设置 MatePad");
        search.setOnClickListener(v -> searchPeers());
        root.addView(search);

        Button on = new Button(this);
        on.setText("开启照片投递");
        on.setOnClickListener(v -> {
            requestPermissionsIfNeeded();
            PhotoWatchService.enable(this);
            refresh();
        });
        root.addView(on);

        Button off = new Button(this);
        off.setText("关闭照片投递");
        off.setOnClickListener(v -> {
            PhotoWatchService.disable(this);
            refresh();
        });
        root.addView(off);

        TextView note = new TextView(this);
        note.setText("\n0.2.0：K70 端不再打开 LocalSend。\n" +
                "MatePad Bridge 会直接使用 LocalSend 协议向已设置的 MatePad 发送照片。\n" +
                "第一次请先点“搜索并设置 MatePad”。");
        note.setTextSize(14);
        root.addView(note);

        setContentView(root);
    }

    private void searchPeers() {
        status.setText("状态：正在搜索 LocalSend 设备…");
        executor.execute(() -> {
            LocalSendClient client = new LocalSendClient(this);
            List<LocalSendClient.Peer> peers = client.discover(4500);
            main.post(() -> showPeerPicker(peers));
        });
    }

    private void showPeerPicker(List<LocalSendClient.Peer> peers) {
        if (peers.isEmpty()) {
            status.setText("状态：🔴 未发现 LocalSend 设备");
            new AlertDialog.Builder(this)
                    .setTitle("未发现设备")
                    .setMessage("请确认 MatePad 与 K70 在同一局域网，且 MatePad 上的 LocalSend 正在运行或允许后台接收。")
                    .setPositiveButton("知道了", null).show();
            return;
        }
        String[] labels = new String[peers.size()];
        for (int i=0;i<peers.size();i++) labels[i] = peers.get(i).label();
        new AlertDialog.Builder(this)
                .setTitle("选择 MatePad")
                .setItems(labels, (d, which) -> {
                    savePeer(peers.get(which));
                    refresh();
                }).show();
    }

    private void savePeer(LocalSendClient.Peer p) {
        getSharedPreferences("state", MODE_PRIVATE).edit()
                .putString("target_alias", p.alias)
                .putString("target_model", p.model == null ? "" : p.model)
                .putString("target_fp", p.fingerprint)
                .putString("target_protocol", p.protocol)
                .putString("target_ip", p.ip)
                .putInt("target_port", p.port)
                .apply();
    }

    private void refresh() {
        SharedPreferences sp = getSharedPreferences("state", MODE_PRIVATE);
        boolean on = sp.getBoolean("enabled", false);
        status.setText(on ? "状态：🟢 照片投递已开启" : "状态：⚪ 照片投递已关闭");
        String alias = sp.getString("target_alias", "");
        String ip = sp.getString("target_ip", "");
        int q = new QueueDb(this).pendingCount();
        target.setText(alias.isEmpty()
                ? "目标：尚未设置\n待发送：" + q + " 张"
                : "目标：" + alias + " · " + ip + "\n待发送：" + q + " 张");
    }

    private void requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            ArrayList<String> ps = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED)
                ps.add(Manifest.permission.READ_MEDIA_IMAGES);
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                ps.add(Manifest.permission.POST_NOTIFICATIONS);
            if (!ps.isEmpty()) requestPermissions(ps.toArray(new String[0]), REQ);
        } else if (Build.VERSION.SDK_INT >= 23 &&
                checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ);
        }
    }
}
