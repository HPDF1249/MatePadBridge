# MatePad Bridge 0.1.2

这是针对 Redmi K70 Ultra + LocalSend + Huawei MatePad Pro 2024 的第一轮修正版。

## 0.1.2 修复

- 修复通知“立即发送 / 不发送”无反应：正式注册 BroadcastReceiver。
- 立即发送时显式向 LocalSend 授权读取 `content://` URI。
- 修复同一张照片因 MediaStore 多次回调而连续产生多条通知的问题。
- 增加 URI 去重和短暂防抖。
- 只查询最近 12 张图片作为事件不带具体 URI 时的兜底，不扫描整个相册。
- 等待照片大小稳定后再通知。
- 保持原照片不移动、不复制、不删除。
- 只处理开启投递之后新增的照片。

## 当前功能

- ON/OFF 总开关
- 新照片检测
- 通知
- 立即发送
- 不发送
- LocalSend 直接接收照片 URI

## 尚未加入

- 稍后发送持久队列
- LocalSend/MatePad 可达状态
- 自动恢复未发送队列
- 快速连拍完整批处理 UI

## 构建

本项目可通过 `.github/workflows/build.yml` 在 GitHub Actions 云端构建，无需 Android Studio。
