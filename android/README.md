# QwenPaw Android

QwenPaw 的安卓原生客户端（Kotlin + Jetpack Compose），直接调用服务器的 `/api/...` 接口，不内嵌网页。功能和界面与 iOS 版一致，两端共用版本号。项目总览见[根目录 README](../README.md)。

- 包名 `local.jason.qwenpaw`，Android 10（API 29）及以上
- 只连接用户填写的服务器；release 只接受证书有效的 HTTPS

## 功能

- 流式聊天：断线、切后台、切网络后自动接回同一任务，不重发消息；可随时停止
- Markdown、代码块、表格、图片与文件；思考过程和工具调用紧挨成组，工具名与实际命令保持原文
- 工具执行时显示离超时还有多久，最后 10 秒变橙色（数据来自 `GET /api/tool-calls/{session_id}/{tool_call_id}`）
- 工具审批，默认“仅本次批准”；长期规则在“更多”里，每次都显式带上 `scope`
- 会话：新建、搜索、分组、置顶、改名、归档、删除；侧边栏顶部切换智能体
- 输入框：模型与思考强度、拍照、相册、文件、粘贴图片（单个不超过 45 MB）、语音输入
- 设置：模型、运行参数、技能、工具、MCP、定时任务、已归档会话、语音输入、用量
- 跨段落选择文字、“选择文字”页、深色模式、大字号、横屏、预测性返回手势、尊重“移除动画”

没有任务完成的推送通知。

## 安全

- Token 和语音 API Key 用 Android Keystore 的密钥加密保存；不进网址、日志和备份
- 不放宽证书校验，不跟随跨站重定向
- MCP 的 `headers`、`env` 不解析、不显示
- 回复里的外部图片只显示为链接，不自动加载
- 明文 HTTP 只在 debug 构建里对 `10.0.2.2`、`127.0.0.1`、`localhost` 开放

## 构建

需要 JDK 17 以上和 Android SDK（platform 37.2、build-tools 37）。`local.properties` 里写 `sdk.dir`，或设置 `ANDROID_HOME`。

```sh
./gradlew testDebugUnitTest     # 单元测试
./gradlew assembleRelease       # 发布包：app/build/outputs/apk/release/
./gradlew assembleMinified      # 与 release 相同的混淆，能连本机模拟后端，仅供测试
```

签名信息从仓库外的 `../../android-signing/signing.properties`（相对本目录）读取（可用 `-Pqwenpaw.signing=路径` 指定），包含 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`。没有这个文件时打出的是未签名包。**密钥丢失后无法覆盖升级已安装的 App。**

## 模拟器里的流程测试

```sh
python3 -I tools/mock_server.py --port 8100 --cut 5   # 本地模拟后端，不含真实数据
./gradlew connectedDebugAndroidTest
```

模拟器用 `http://10.0.2.2:8100` 访问，测试账号写在 `tools/mock_server.py` 开头，只对模拟后端有效。

## 代码结构

| 目录 | 内容 |
|---|---|
| `core/` | 无损 JSON、偏好、加密存储 |
| `model/` | 数据类型、Markdown 解析、聊天条目、定时任务草稿 |
| `net/` | HTTP、SSE 解析、流式合并、全部接口 |
| `state/` | 登录、工作区、会话（续接逻辑）、上传、语音 |
| `ui/` | 界面 |

## 第三方

AndroidX / Jetpack Compose、OkHttp、kotlinx.coroutines（Apache-2.0），commonmark-java（BSD-2-Clause）。图标路径多数取自 [Feather](https://feathericons.com)（MIT）与 [Lucide](https://lucide.dev)（ISC）。
