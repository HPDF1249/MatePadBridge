# MatePad Bridge 0.2.0

目标设备：Redmi K70 Ultra → Huawei MatePad Pro 2024（MatePad 端继续运行 LocalSend）。

## 核心变化

0.2.0 不再通过 Android ACTION_SEND 打开 K70 上的 LocalSend。
MatePad Bridge 自己实现 LocalSend v2 发送端：

1. UDP 组播发现 LocalSend 设备（224.0.0.167:53317）
2. 必要时对当前 /24 网段执行短时兜底探测
3. 记住目标设备 fingerprint / IP / protocol / port
4. 调用 `/api/localsend/v2/prepare-upload`
5. 调用 `/api/localsend/v2/upload`
6. 把照片直接发送给 MatePad 上的 LocalSend

## 第一次安装后的步骤

1. 打开 MatePad 上的 LocalSend。
2. K70 打开 MatePad Bridge。
3. 点击“搜索并设置 MatePad”。
4. 在设备列表中点选 MatePad。
5. 点击“开启照片投递”。
6. 单拍一张照片测试。

新照片通知提供：
- 立即发送
- 稍后发送
- 不发送

通知按钮现在直接进入已经运行的前台 Service，不再依赖 BroadcastReceiver 再启动其它 App，
用于减少 HyperOS 下按钮偶发无响应的问题。

## 队列

“稍后发送”或设备不可达时会持久保存在 SQLite 队列。
只要总开关 ON，服务每 20 秒尝试恢复发送。
总开关 OFF 时停止服务，但队列不会删除；再次 ON 会恢复。

## 当前已知限制

- 如果 MatePad 的 LocalSend 开启了 PIN，0.2.0 会保留队列并提示；PIN 输入将在后续版本加入。
- LocalSend 接收端如果没有开启“快速保存/自动接受”一类选项，MatePad 端仍可能需要确认接收；这是接收端策略。
- 复杂网络、访客 Wi‑Fi/AP 隔离可能阻止局域网发现。
