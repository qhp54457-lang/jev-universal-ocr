<div align="center">
  <img src="./docs/screenshots/app_icon.png" alt="Jev Universal OCR" width="88" />
  <h1>Jev Universal OCR (Jev 离线副驾)</h1>
  <p><strong>On-Device Offline OCR Chat Copilot for Android 11+ · Screenshots Never Uploaded · Never Auto-Sends</strong></p>
  <p>
    <a href="./README.md">简体中文</a> · <strong>English</strong> · <a href="./PRIVACY.md#english-summary">Privacy Policy</a> · <a href="https://github.com/qhp54457-lang/jev-universal-ocr/releases">Download APK</a>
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

> Derivative work based on the MIT-licensed project [jev-chat/jev-chat-jarvis](https://github.com/jev-chat/jev-chat-jarvis). Full [LICENSE](./LICENSE) and [NOTICE](./NOTICE) are preserved. This fork is independent and not endorsed by the original authors.

---

## Preview & Architecture

<table>
  <tr>
    <td align="center"><img src="./docs/screenshots/preview_01_floating_hud.png" alt="Floating Copilot & Intent Judgment" width="210" /></td>
    <td align="center"><img src="./docs/screenshots/preview_02_replies_context.png" alt="Transparent Preview & Ranked Replies" width="210" /></td>
    <td align="center"><img src="./docs/screenshots/preview_03_ocr_correction.png" alt="1-Tap Interactive OCR Correction" width="210" /></td>
    <td align="center"><img src="./docs/screenshots/preview_04_privacy_offline.png" alt="On-Device Offline Privacy Architecture" width="210" /></td>
  </tr>
  <tr>
    <td align="center"><sub><b>1. Offline OCR & Intent Judgment</b></sub></td>
    <td align="center"><sub><b>2. Live Preview & Ranked Replies</b></sub></td>
    <td align="center"><sub><b>3. 1-Tap Manual OCR Correction</b></sub></td>
    <td align="center"><sub><b>4. Zero Upload & Never Auto-Sends</b></sub></td>
  </tr>
</table>

---

## Key Features

- **Universal On-Device Offline OCR**
  - Uses Android 11+ `AccessibilityService.takeScreenshot()` together with bundled offline ML Kit recognizers (Chinese + Latin dual engines) to read chats even in apps whose accessibility node tree is empty (such as WeChat 8.0.76+).
  - Overlapping dual-tile high-resolution recognition + bubble background color sampling + geometric left/right margin alignment automatically separate incoming (`other`) vs. outgoing (`me`) bubbles while filtering vertical wallpaper text, 12h/24h timestamps, and system notices.
  - Dynamically adapts to real `status_bar_height` (punch-hole / Dynamic Island) and screen-density-based bottom input bar reserves (including tall 20:9 full-screen devices) so the latest bottom message is never clipped.
- **Transparent Recognition Preview + One-Tap Manual Correction**
  - The floating HUD card displays the exact conversation fed to Jev, with an interactive **Correction** editor to fix OCR typos, toggle `other ↔ me` speaker ownership, remove noise, add missed lines or sticker meanings, and re-run immediately.
- **Per-Contact Personality & Reply Tone (with 5 Preset Templates)**
  - Customize each contact's communication habits and your personal reply tone by chat title/nickname, switching naturally between partner, manager, client, and friends.
- **Rolling Cross-Screen Context Memory (In-RAM)**
  - `SessionHistoryBuffer` maintains rolling context isolated per `(appPackage, contactTitle)` with OCR-tolerant overlap stitching, plus optional local history and keyword-matched knowledge notes.
- **Strict App Allowlist & Manual Floating Bubble**
  - Floating bubble appears **only** on apps you explicitly enable (WeChat by default; visual toggle grid for WeChat, WeCom, QQ, DingTalk, Feishu, Xiaohongshu, WhatsApp, Telegram, IdleFish, Weibo, or custom package names) and automatically hides elsewhere.
  - Manual trigger by default (tap bubble or top-bar `↻` refresh when switching chats) — never runs background polling and never auto-sends messages.

---

## Privacy & Security Guarantees

See [PRIVACY.md](./PRIVACY.md#english-summary) for full details:

1. **Screenshots Never Leave Your Device**: Captured bitmaps are processed strictly in RAM by bundled offline ML Kit models and immediately recycled (`bmp.recycle()`). No images are saved to disk or uploaded.
2. **HTTPS-Only Direct Connections**: `AndroidManifest.xml` sets `usesCleartextTraffic="false"` and `allowBackup="false"`, and `HttpJson` enforces `https://` in code. Text is sent directly only to the API endpoints you configure — zero author servers or relay backends.
3. **Never Auto-Sends**: Candidate replies are filled into the input box or copied to the clipboard; you always press Send yourself. Never interacts with transfers, red packets, or payment screens, and strictly respects `FLAG_SECURE`.
4. **Zero Chat Logging**: Neither `logcat` nor the optional on-device crash diagnostics ever write chat text or API keys.

---

## Quick Start

1. Download the latest `arm64-v8a` APK from [Releases](https://github.com/qhp54457-lang/jev-universal-ocr/releases) (requires Android 11+), or build from source below.
2. Open the app and enable **Accessibility Service** and **Display over other apps** from the home checklist. *(On Xiaomi HyperOS / Android 13+, if Accessibility is restricted for sideloaded APKs, open App Info → scroll to bottom → enable "Allow restricted settings".)*
3. Open **Settings** and configure your own HTTPS endpoints:
   - **Judge API (Jev)**: Bocha Jev (`https://jev.bocha.cn`), OpenRouter, TypeSafe, Vercel AI Gateway, OpenCode Zen, or a custom URL.
   - **Reply API**: Any OpenAI-compatible HTTPS `/v1` endpoint (e.g., DeepSeek, Zhipu, DashScope/Qwen, OpenRouter, etc.).
4. Choose which chat apps may show the floating bubble under **Allowed Apps** (WeChat is enabled by default).
5. Enter any chat → tap the floating `Jev` bubble (or header `↻` when switching contacts) → inspect the judgment & tap a candidate reply to fill or copy.

---

## Building from Source

### Prerequisites
- JDK 17
- Android SDK (`compileSdk = 35`, `minSdk = 30`, `arm64-v8a`)
- Gradle 8.9 (or use the included `./gradlew`)

### Run Unit Tests & Debug Build

```bash
# Run all JVM unit tests
./gradlew testDebugUnitTest

# Build Debug APK
./gradlew assembleDebug
```

### Signed Release Build (Keep Keystore Outside Repo)

Create a signing properties file **outside** this repository (e.g. `~/keys/jev-release.properties`):

```properties
storeFile=/path/to/your-release.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

Point `JEV_KEYSTORE_PROPS` to that file and assemble the release APK:

```bash
# macOS / Linux
JEV_KEYSTORE_PROPS=~/keys/jev-release.properties ./gradlew assembleRelease

# Windows PowerShell
$env:JEV_KEYSTORE_PROPS = "C:\path\to\jev-release.properties"
.\gradlew.bat assembleRelease
```

The signed APK is output to `app/build/outputs/apk/release/app-release.apk`.

---

## Changelog & License

- Changelog: [CHANGELOG.md](./CHANGELOG.md)
- License: **MIT License** — see [LICENSE](./LICENSE) and [NOTICE](./NOTICE).
- Upstream credit: Based on [jev-chat/jev-chat-jarvis](https://github.com/jev-chat/jev-chat-jarvis).

---

<div align="center">
  <p>If this offline copilot helps you navigate tricky chats with privacy intact, consider giving it a ⭐ <b>Star</b> to follow future releases — Issues and PRs are always welcome!</p>
</div>
