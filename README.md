# MatePad Bridge 0.1.1

专为 Redmi K70 Ultra → LocalSend → Huawei MatePad Pro 2024 的第一版测试工程。

## 目标

拍照后由系统 MediaStore 发现新照片；等待写入稳定；弹出通知：

- 立即发送
- 不发送

立即发送使用 Android `ACTION_SEND` + `content://` URI，把真实照片交给 LocalSend。

## 设计原则

- 不依赖 MacroDroid
- 不扫描整个 DCIM/Camera
- 不移动/复制/删除原照片
- 开关关闭时不处理新照片
- 开启后只接受开启时间之后新增的照片
- MediaStore ContentObserver 作为主要触发
- 快速变化时只回查最近 12 张图片，而不是扫描整个相册
- 文件大小稳定后才弹通知
- 启动后/重启后如果开关仍为 ON，会尝试恢复监听

## 本版刻意未加入

- LocalSend 可达状态
- 稍后发送队列
- 发送状态持久化
- 自动选择指定 MatePad
- 快速连拍完整队列 UI

这些应该在 0.2 中加入。

## 云端构建

本项目包含 `.github/workflows/build.yml`。GitHub Actions 会在云端使用 JDK 17 + Gradle 8.10.2 构建 Debug APK，并把 APK 作为 Artifact 提供下载。

## 首次测试

1. 安装 APK。
2. 允许照片/视频权限。
3. 允许通知权限。
4. 开启“照片投递”。
5. 在 HyperOS 的应用设置中允许本应用自启动/后台运行（如果系统提供）。
6. 保持 LocalSend 已经按你目前成功的方式配置。
7. 单拍一张。
8. 点击“立即发送”。
9. Android 分享界面中选择 LocalSend（若出现选择界面）。
10. 在 LocalSend 中选择 MatePad。

注意：这一版的重点是验证 `content://` URI → LocalSend 链路。LocalSend 可达检测和自动设备选择放到下一版，避免把多个未知变量同时引入。

