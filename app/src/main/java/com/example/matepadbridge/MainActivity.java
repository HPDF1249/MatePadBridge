package com.example.matepadbridge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.Gravity;

public class MainActivity extends Activity {
    private static final int REQ = 1001;
    private TextView status;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        buildUi();
        requestPermissionsIfNeeded();
        updateStatus();
    }

    private void buildUi() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 64, 48, 48);
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("MatePad Bridge");
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);
        box.addView(title, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, 32, 0, 24);
        box.addView(status, new LinearLayout.LayoutParams(-1, -2));

        Button on = new Button(this);
        on.setText("开启照片投递");
        on.setOnClickListener(v -> {
            requestPermissionsIfNeeded();
            PhotoWatchService.enable(this);
            updateStatus();
        });
        box.addView(on, new LinearLayout.LayoutParams(-1, -2));

        Button off = new Button(this);
        off.setText("关闭照片投递");
        off.setOnClickListener(v -> {
            PhotoWatchService.disable(this);
            updateStatus();
        });
        box.addView(off, new LinearLayout.LayoutParams(-1, -2));

        TextView info = new TextView(this);
        info.setText("\n第一版目标：新拍照片 → 提示 → LocalSend。\n"
                + "原照片不会移动、复制或删除。不会扫描整个相册。\n\n"
                + "如果系统提供“自启动/后台运行”权限，请允许本应用，以便锁屏后继续监听。");
        info.setTextSize(14);
        box.addView(info, new LinearLayout.LayoutParams(-1, -2));

        setContentView(box);
    }

    private void updateStatus() {
        boolean on = getSharedPreferences("state", MODE_PRIVATE)
                .getBoolean("enabled", false);
        status.setText(on ? "状态：🟢 已开启" : "状态：⚪ 已关闭");
    }

    private void requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.POST_NOTIFICATIONS}, REQ);
            } else if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ);
            }
        } else if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ);
        }
    }
}
