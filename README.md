<div align="center">
  <img src="./docs/screenshots/app_icon.png" alt="Jev 离线副驾" width="88" />
  <h1>Jev 离线副驾（Jev Universal OCR）</h1>
  <p><strong>全应用本机离线 OCR 读屏 · 看懂潜台词再回消息 · 绝不上传截图 · 永不自动发送</strong></p>
  <p>
    <strong>简体中文</strong> · <a href="./README.en.md">English</a> · <a href="./PRIVACY.md">隐私说明</a> · <a href="https://github.com/qhp54457-lang/jev-universal-ocr/releases">下载 APK</a>
  </p>
  <p>
    <a href="https://github.com/qhp54457-lang/jev-universal-ocr/releases">
      <img src="https://img.shields.io/github/v/release/qhp54457-lang/jev-universal-ocr?color=4F46E5&label=Release" alt="Latest Release" />
    </a>
    <img src="https://img.shields.io/badge/Android-11%2B%20(arm64--v8a)-16A34A" alt="Android 11+" />
    <img src="https://img.shields.io/badge/OCR-On--Device%20Offline%20ML%20Kit-0284C7" alt="Offline OCR" />
    <a href="./LICENSE">
      <img src="https://img.shields.io/badge/License-MIT-6366F1" alt="MIT License" />
    </a>
    <a href="https://github.com/qhp54457-lang/jev-universal-ocr/stargazers">
      <img src="https://img.shields.io/github/stars/qhp54457-lang/jev-universal-ocr?style=social" alt="GitHub Stars" />
    </a>
  </p>
</div>

> 本项目基于 MIT 开源项目 [jev-chat/jev-chat-jarvis](https://github.com/jev-chat/jev-chat-jarvis) 二次开发，保留完整 [LICENSE](./LICENSE) 与 [NOTICE](./NOTICE)，不代表原作者出品或背书。

---

## 界面与核心效果一览

<table>
  <tr>
    <td align="center"><img src="./docs/screenshots/preview_01_floating_hud.png" alt="悬浮副驾与意图判读" width="210" /></td>
    <td align="center"><img src="./docs/screenshots/preview_02_replies_context.png" alt="识别预览与排序回复" width="210" /></td>
    <td align="center"><img src="./docs/screenshots/preview_03_ocr_correction.png" alt="交互式一键纠错重算" width="210" /></td>
    <td align="center"><img src="./docs/screenshots/preview_04_privacy_offline.png" alt="本机离线隐私架构" width="210" /></td>
  </tr>
  <tr>
    <td align="center"><sub><b>1. 离线识屏 + 意图风险判读</b></sub></td>
    <td align="center"><sub><b>2. 识别透明预览 + 排序候选</b></sub></td>
    <td align="center"><sub><b>3. 错字/归属一键纠错重算</b></sub></td>
    <td align="center"><sub><b>4. 截图不上传 · 永不自动发</b></sub></td>
  </tr>
</table>

---

## 核心特性

- **全应用本机离线 OCR 读屏**
  - 通过 Android 11+ `AccessibilityService.takeScreenshot()` + 内置离线 ML Kit（中文 + 拉丁双模型）识别当前聊天界面，即使在微信等无障碍控件树为空的应用上也能直接读取对话。
  - 双切片高清识别 + 气泡底色像素采样 + 几何左右边距分边，自动区分 `[对方]` / `[我]`，过滤竖排壁纸文字、12/24 小时制时间戳与系统提示条。
  - 动态适配不同屏幕比例（含 20:9 全面屏底部输入框与挖孔/灵动岛状态栏高度），不裁切底部最新消息。
- **识别透明可见 + 一键手动纠错**
  - 悬浮卡片直接展示“Jev 识别到的对话”，支持点 **「纠错」** 修改错字、一键切换 `对方 ↔ 我`、删噪或补充表情包含义并立即重算。
- **联系人专属性格与回复语气（含 5 套一键模板）**
  - 按聊天顶部昵称/备注名配置不同人的**对方性格与沟通特点**与**我的回复语气提示**，面对伴侣、领导、客户、朋友自动切换分寸。
- **跨屏上下文记忆（纯内存滚动衔接）**
  - 内置 `SessionHistoryBuffer`，按 `(应用包名, 联系人)` 严格隔离，跨屏聊多轮时自动衔接前文不失忆；同时支持可选的本机历史与知识库笔记。
- **严格应用白名单 & 极简手动悬浮球**
  - 仅在勾选的应用表面显示悬浮球（默认仅勾选微信，可在设置页可视化勾选企业微信、QQ、钉钉、飞书、小红书、WhatsApp、Telegram、闲鱼、微博或自定义包名），切回桌面或未勾选应用自动隐藏。
  - 默认手动点悬浮球或顶栏 `↻` 才触发一次截屏与分析，不后台偷跑、不自动发消息。

---

## 隐私与安全边界

详细说明见 [PRIVACY.md](./PRIVACY.md)，核心原则如下：

1. **截图绝不上传**：截图仅在手机内存中完成离线 ML Kit OCR 后立即 `recycle()` 释放，不落盘、不上传任何服务器。
2. **强制 HTTPS 直连**：`AndroidManifest.xml` 显式关闭明文流量与云备份（`usesCleartextTraffic="false"`、`allowBackup="false"`），`HttpJson` 代码层强制校验 `https://`，仅直连你自己配置的模型接口，无任何作者后端或中转服务器。
3. **绝不自动发送**：所有候选回复均需你手动点击复制/填入并由你本人确认发送；不触碰转账、红包与支付界面；遵循系统 `FLAG_SECURE` 保护。
4. **零聊天日志**：`logcat` 与本地崩溃诊断仅记录状态计数或精简异常堆栈，绝不写入聊天正文或 API 密钥。

---

## 下载与快速上手

1. 前往本仓库 [Releases 页面](https://github.com/qhp54457-lang/jev-universal-ocr/releases) 下载最新 `arm64-v8a` 安装包（要求 Android 11+），或参考下方步骤自行编译。
2. 安装后按首页清单依次开启 **无障碍服务** 与 **悬浮窗权限**（小米/澎湃 OS 如遇受限制设置提示，长按应用图标 → 应用信息 → 底部开启「允许受限制的设置」即可）。
3. 进入 **接口与模型设置**：
   - **判断接口（Jev）**：支持博查 Jev（`https://jev.bocha.cn`）、OpenRouter、TypeSafe、Vercel AI Gateway、OpenCode Zen 或自定义地址；
   - **回复接口**：支持任意 HTTPS OpenAI 兼容 `/v1` 接口（如 DeepSeek 官方、智谱、通义百炼、OpenRouter 等）。
4. 在 **悬浮窗生效应用** 中勾选需要显示悬浮球的聊天 App（默认微信）。
5. 打开聊天窗口 → 点悬浮球或顶栏 `↻` 离线识别并生成建议 → 点候选卡片即可填入或复制。

---

## 自行编译（开发者）

### 环境要求
- JDK 17
- Android SDK（`compileSdk = 35`、`minSdk = 30`，即 Android 11+，`arm64-v8a`）
- Gradle 8.9（或使用仓库自带 `./gradlew`）

### 单元测试与 Debug 编译

```bash
# 运行全部 JVM 单元测试
./gradlew testDebugUnitTest

# 编译 Debug APK
./gradlew assembleDebug
```

### 发布版签名构建（密钥不入库）

在仓库**外部**创建签名配置文件（例如 `~/keys/jev-release.properties`）：

```properties
storeFile=/path/to/your-release.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

通过环境变量 `JEV_KEYSTORE_PROPS` 指定该文件后执行打包：

```bash
# macOS / Linux
JEV_KEYSTORE_PROPS=~/keys/jev-release.properties ./gradlew assembleRelease

# Windows PowerShell
$env:JEV_KEYSTORE_PROPS = "C:\path\to\jev-release.properties"
.\gradlew.bat assembleRelease
```

编译产物位于 `app/build/outputs/apk/release/app-release.apk`。

---

## 更新日志与开源协议

- 更新日志见 [CHANGELOG.md](./CHANGELOG.md)。
- 开源协议：**MIT License**，详见 [LICENSE](./LICENSE) 与 [NOTICE](./NOTICE)。
- 致谢上游：基于 [jev-chat/jev-chat-jarvis](https://github.com/jev-chat/jev-chat-jarvis) 二次开发。

---

<div align="center">
  <p>如果这个离线副驾帮你在聊天时少踩过坑，欢迎右上角顺手点个 ⭐ <b>Star</b>，后续新版本更新不会迷路，也欢迎提 Issue 和 PR！</p>
</div>
