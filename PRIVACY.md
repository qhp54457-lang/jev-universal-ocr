# 隐私说明 / Privacy Policy

<p align="center">
  <a href="#中文说明">简体中文</a> · <a href="#english-summary">English</a>
</p>

---

## 中文说明

**Jev 离线副驾（Jev Universal OCR）** 基于 MIT 开源项目 [jev-chat/jev-chat-jarvis](https://github.com/jev-chat/jev-chat-jarvis) 二次开发。本项目为纯客户端开源软件，**不运营任何后端服务器，作者收不到、也看不到你的任何聊天内容或密钥**。

### 1. 会离开你设备的数据
仅在**你主动点击悬浮球 / `↻` / 重试**时，以下文字信息会通过 **HTTPS 加密通道**直连发送到**你自己在设置页配置的模型接口**：

- **判断接口（Jev）**：本机离线 OCR 识别出的当前对话文字与发言方标记（`me` / `other`）、你填写的关系/背景、命中的本机笔记及上下文历史。
- **回复接口（OpenAI 兼容）**：同一段对话文字、你配置的联系人性格/回复语气提示、Jev 实时判读参考。
- **请求鉴权**：你在设置页填写的 API Key 仅放在对应接口的 `Authorization` 请求头中，绝不发往其他地址。

第三方模型服务商如何处理你发送的文本，受你所选服务商各自的隐私政策约束。

### 2. 绝不离开你设备的数据
- **屏幕截图**：仅用于本机内存中的离线 ML Kit 文字识别，识别完成后立即释放，**绝不保存为图片文件、绝不上传网络**。
- **本地配置与知识库**：API Key、接口地址、应用白名单、联系人性格/语气、笔记与可选历史记录全部存放在 App 私有目录（`allowBackup="false"`，其他应用不可读，不参与云备份）。
- **本地崩溃诊断**：若运行期间拦截到异常，仅在本机私有目录记录时间戳、异常类名与精简堆栈，**绝不包含聊天正文或密钥**，且可随时在首页一键清除。
- **无第三方统计与广告**：不含广告 SDK、不含埋点统计 SDK、不读取通讯录/定位/通话记录。

### 3. 权限与安全边界

| 权限 | 用途 | 明确不做 |
|---|---|---|
| 无障碍服务（含截屏能力） | 手动触发时截取当前聊天窗口做本机离线 OCR，及填入输入框 | 不后台偷截、不自动点发送、不操作转账/红包/支付 |
| 悬浮窗 | 仅在你勾选的白名单应用上显示副驾卡片 | 不在桌面或未勾选应用显示 |
| 网络（强制 HTTPS） | 访问你自行配置的模型接口 | 禁止明文 HTTP，不连任何作者服务器 |
| 前台保活通知 | 降低系统后台误杀无障碍服务的概率 | 不推送营销/广告通知 |

### 4. 你的控制权
- 设置页可随时开启/关闭「记录聊天历史」（默认关闭），并支持一键「清空知识库与历史」。
- 可随时切换任意自建或官方 HTTPS 模型接口。
- 卸载应用即彻底清除本机全部数据。

---

## English Summary

**Jev Universal OCR** is a purely client-side, MIT-licensed Android application based on [jev-chat/jev-chat-jarvis](https://github.com/jev-chat/jev-chat-jarvis). **No backend servers are operated by the author; the author never receives, stores, or sees your chats or API keys.**

- **Screenshots stay 100% on-device**: Captured via Android 11+ `AccessibilityService.takeScreenshot()` only when you trigger capture, processed in RAM by bundled offline ML Kit OCR models, and recycled immediately. No screenshots are written to storage or uploaded.
- **Direct HTTPS-only requests to your own endpoints**: `usesCleartextTraffic="false"`, `allowBackup="false"`, and code-level `https://` enforcement ensure recognized chat text and your configured prompts go strictly to the model APIs you specify.
- **Never auto-sends & never touches payments**: Selected replies are filled into the text field or copied to the clipboard so you always confirm and press Send yourself. Money transfers, red packets, and `FLAG_SECURE` screens are never touched.
- **Local-only private storage**: API keys, settings, app allowlist, per-contact personas, notes, optional history (OFF by default), and privacy-safe crash diagnostics (exception class + stack frames only, zero chat text) reside solely in Android app-private storage and are wiped on uninstall or one-tap clear.
- **Zero ads, zero telemetry**: No analytics SDKs, no tracking, no contacts/location access.
