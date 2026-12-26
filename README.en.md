# QwenPaw Mobile

[简体中文](README.md) | **English**

A third-party mobile client for QwenPaw, for iPhone and Android, that connects directly to your own self-hosted server. Both apps are native (SwiftUI / Jetpack Compose), with no embedded web page and the same features.

> Unofficial project. Built against the QwenPaw 2.3.1 backend API. A source comparison found no incompatible changes to the endpoints used in 2.3.1.post1, but it has not been tested live. Other versions are untested. The interface is currently in Simplified Chinese only.

## Screenshots

| Sidebar | Chat | Tool calls | Approval |
|---|---|---|---|
| ![Sidebar](docs/screenshots/sidebar.png) | ![Chat](docs/screenshots/chat.png) | ![Tool calls](docs/screenshots/tools.png) | ![Approval](docs/screenshots/approval.png) |

| Model picker | Editing a scheduled task | Pasting an image | Light mode |
|---|---|---|---|
| ![Model picker](docs/screenshots/models.png) | ![Editing a scheduled task](docs/screenshots/cron.png) | ![Pasting an image](docs/screenshots/paste.png) | ![Light mode](docs/screenshots/light.png) |

These are from the iOS app, taken against the local mock server with sample data only.

## Features

- **Chat:** streaming replies with Markdown, code blocks, tables and reasoning. After a dropped connection or a trip to the background, the app reattaches to the running task without sending your message again.
- **Text selection:** select freely across headings, lists and paragraphs. The Select Text page also spans code blocks and tables.
- **Tool approval:** approve or deny in the chat. Approvals apply once by default.
- **Tool countdown:** when a tool has a time limit, its row shows the time left before it times out. The Android app also shows when it will move to the background.
- **Voice input:** record, transcribe into the message box, edit, then send. Your QwenPaw server does the transcription by default (enable Voice Transcription in the web console first), or add your own SiliconFlow API key in Settings → 语音输入 to connect directly.
- **Attachments:** take a photo, pick from Photos or Files, or paste images, videos and files straight into the message box.
- **Models:** switch model and thinking effort next to the message box. Models are split into online and local, with collapsible providers.
- **Conversations:** switch between agents, search, group, pin, rename, archive and delete.
- **Settings:** scheduled tasks, skills, tools, MCP, runtime parameters and usage, plus version and author information.
- **Display:** dark mode, landscape and large text sizes.

## Install

All packages are in [Releases](../../releases/latest). Open the app and enter your server address, username and password. The server must use HTTPS with a valid certificate.

### Android

Requires Android 10 or later. Download `QwenPaw-Android-*.apk` and install it, allowing installs from unknown sources when asked.

### iPhone

Requires iOS 26 or later. Download `QwenPaw-iOS-*-unsigned.ipa`, sign it with your own certificate or signing tool, then install it.

If you see “无法写入钥匙串” (cannot write to keychain), the signature is most likely missing the application identifier entitlement; try another signing method.

## Build from source

### Android

Requires JDK 17+ and the Android SDK. See [android/README.md](android/README.md) (Chinese) for build, signing and test steps.

### iPhone

Requires an Xcode version with the iOS 26 SDK, and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

```bash
cd ios
brew install xcodegen
xcodegen generate
open QwenPaw.xcodeproj
```

To run on a device, choose your Team under Signing & Capabilities in Xcode and change the bundle ID to your own.

## Tests

These are for the iOS app; run every command inside `ios/`.

Unit tests:

```bash
xcodebuild test -project QwenPaw.xcodeproj -scheme QwenPaw -destination 'platform=iOS Simulator,name=iPhone 17 Pro Max'
```

UI tests run against a local mock server, so no real server is needed. Start it in one terminal:

```bash
python3 -I Tools/mock_server.py --cut 5
```

Then run the tests in another. Screenshots are saved to the directory you pass:

```bash
Tools/build-uitests.sh && Tools/uitest.sh /tmp/qwenpaw-shots
```

You can also connect a Debug build to the mock server by hand: address `http://127.0.0.1:8099`, username `tester`, password `tester-pass`.

## Code layout

| Directory | Contents |
|---|---|
| `ios/App/Core` | Preferences, keychain and JSON |
| `ios/App/Networking` | API requests, SSE parsing, merging of streamed events |
| `ios/App/Models` | Conversation and message models, Markdown parsing |
| `ios/App/State` | Login, conversation list and approvals, per-conversation state |
| `ios/App/Views` | Interface |
| `ios/Tests`, `ios/UITests` | Unit tests and UI tests |
| `ios/Tools` | Mock server and build scripts |
| `android/` | Android app; layout in [android/README.md](android/README.md) |

Please keep these rules when changing the code:

- After a disconnect, only query status, reattach to the task or reread history. Never resend a user message automatically.
- Before saving runtime parameters, reread the full JSON and change only the target field.
- Always send `scope` explicitly for approvals, with `once` as the default.

The only third-party dependency of the iOS app is [swift-markdown](https://github.com/swiftlang/swift-markdown); see the Android README for its own.

## Buy me a coffee ☕

If this project helps you, you can buy me a coffee. Tips are entirely voluntary.

| WeChat Pay | Alipay |
|:---:|:---:|
| <img src="docs/sponsor/wechat.png" width="260" alt="WeChat Pay QR code"> | <img src="docs/sponsor/alipay.png" width="260" alt="Alipay QR code"> |

## Contact

- Coolapk (酷安): **开高达的少女**
- Email: [admin@jzy.qzz.io](mailto:admin@jzy.qzz.io)

Please report problems in [Issues](../../issues) with your phone's OS version, the app version and the QwenPaw version. Do not post your server address, password or token.

## License

[MIT](LICENSE). You may use, modify and distribute the code freely, including commercially, as long as you keep the copyright and license notice.
