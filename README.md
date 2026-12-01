# QQ 机器人桥（QQ Bot Bridge）

一个 **LSPosed 模块 + 原生 Android 设置页**：在手机 QQ 的聊天页里注入一个原生浮层，
用来切换「用户 / 机器人」双视角、观察当前聊天页的元素类型，并测试 QQ 机器人开放平台
API v2 的 access_token 与群消息发送。

- 包名：`top.aryun.qqbotlsp`
- 版本：`1.1.0`（versionCode 2）
- `minSdk 29`，`targetSdk 36`，编译 SDK 37（Android 17）
- 无 WebView、无 Compose、无第三方 UI 依赖；设置页和 QQ 内浮层都是平台 View。
- LSPosed 作用域：`com.tencent.mobileqq`

---

## 1. 三个需求的落点

### 1）支持 LSPosed，并接管聊天页

- `assets/xposed_init` → `top.aryun.qqbotlsp.xposed.HookEntry`
- `META-INF/xposed/module.prop` + `META-INF/xposed/scope.list` + `xposedscope` 数组
- Hook 点很克制：只挂 `Activity.onResume / onDestroy / onBackPressed`，识别聊天页后
  把原生浮层加到 QQ 的 DecorView 上，不碰 QQ 的数据库、消息模型、发送链路。
- 聊天页内的 `ChatObserver` 遍历当前可见 View，统计七类元素：
  文本、图片、语音、表情、卡片、视频、文件。只统计类型，不保存正文。
- 图片手动 hook：聊天页里点「识图」→ 直接点 QQ 聊天中的一张图片，模块会从
  `ImageView` 抓取当前 bitmap，写入本应用缓存，再调用视觉接口；不会自动扫描或上传相册。
- 聊天页自己的 `onBackPressed` 也会补 hook；Android 13+ 另外注册
  `OnBackInvokedCallback`，浮层打开时按返回先收起浮层。

### 2）原生 Android 17 界面

- `targetSdk 36`，edge-to-edge，系统栏透明，刘海/手势条安全区处理。
- API 31+ 读取系统 `system_accent1_*` 动态主色，深浅色自动适配。
- 大圆角卡片、原生 View、`RippleDrawable`、`ValueAnimator` 动画、触觉反馈。
- 设置页和 QQ 内浮层使用同一套 `Palette / Ui / RoleSwitch / ChatPreview` 代码，
  没有网页壳。

### 3）在 QQ 内切换用户 / 机器人

- 聊天页右上角出现「BOT · 用户视角」胶囊。
- 点开是原生底部浮层：身份开关、消息预览、当前可见聊天元素统计。
- 切到「机器人视角」后，机器人消息从左侧逐条滑到右侧，用户消息滑到左侧；
  切回用户视角反向动画。`ChatPreview` 里是同一套真实绘制逻辑。
- 选择会保存在 QQ 进程的 `qqbot_overlay` SharedPreferences 中，下次进聊天保持。

> **边界说明**：本版移动的是模块注入的会话预览，不是把 QQ 数据库里的
> `MessageRecord.isSend` 改写掉。直接改 QQ 原生消息方向需要针对具体 QQ 版本做逆向，
> 还会影响撤回、引用、发送状态，存在封号和数据库损坏风险，所以本版刻意不做。
> 如果你需要「连 QQ 原生气泡方向一起改」的实验分支，应该锁定一个 QQ 版本后单独适配。

---

## 2. 安装

1. 手机已安装并启用 LSPosed（Magisk / KernelSU / APatch 任一方案）。
2. 安装 `QQBotBridge-1.1.0.apk`（同一签名用于后续升级）。
3. 打开 LSPosed 管理器 → 模块 → 启用「QQ 机器人桥」。
4. 作用域只勾选 **QQ**（`com.tencent.mobileqq`）。
5. 强制停止 QQ，再重新打开（必须让 QQ 进程重新注入）。
6. 打开任意单聊/群聊，右上角应该出现 `BOT · 用户视角` 胶囊。
7. 点胶囊 → 切「机器人视角」→ 看机器人消息逐条从左边滑到右边。

如果胶囊没出现：

- 确认作用域是 `com.tencent.mobileqq`，不是 TIM；
- 在 LSPosed 日志里搜索 `QQBotLSP`，能看到 `overlay attached to ...ChatActivity`；
- 部分深度定制 QQ 的聊天页类名可能不含 `ChatActivity` / `AIOActivity`，需要按版本补规则。

---

## 3. 构建

无需 Gradle：

```bash
export ANDROID_HOME=/opt/android-sdk
./build.sh
# 产物：out/QQBotBridge-1.1.0.apk
```

依赖：

- JDK 17
- `platforms/android-37.1/android.jar`
- `build-tools/36.0.0`
- `libs/api-82.jar`（Xposed 编译桩，已随仓库带上）
- arm64 环境下自动使用 `/opt/tools/arm64-tools/build-tools` 的 aapt2 / zipalign

首次构建会生成 `keystore.jks`（口令 `qqbotlsp`）。保留它才能覆盖安装升级；
丢了就只能卸载重装。

---

## 4. 机器人 API

设置页的「BOT API」卡片按官方文档实现：

| 用途 | 请求 |
|---|---|
| 获取凭证 | `POST https://api.bot.qq.com/app/getAppAccessToken`，body `{appId, clientSecret}` |
| 鉴权 | `Authorization: QQBot {access_token}` |
| 机器人信息 | `GET https://api.bot.qq.com/users/@me` |
| 发群消息 | `POST https://api.bot.qq.com/v2/groups/{group_openid}/messages`，`msg_type=0` |

- 填 AppID / AppSecret → 「验证凭证」；成功后 access_token 只放内存，不落盘。
- 群 OpenID 从 `GROUP_AT_MESSAGE_CREATE` / `GROUP_MESSAGE_CREATE` 事件里取。
- 「被动回复消息 ID」填事件里的 `msg_id`，60 分钟内可回复；不填就是主动消息，
  受平台主动消息权限和频控限制。
- 错误按 `err_code` 展示，不依赖 `message` 文案。
- 官方文档建议在服务端获取 access_token；本应用是个人本机调试工具，直连仅用于自测。
  正式机器人请把凭证放到服务端，客户端不要持有 AppSecret。

---

## 4.1 识图回发（新增）

1. 在设置页「识图回发」填写 OpenAI 兼容的 `Base URL`、`API Key`、模型（如 `gpt-4o-mini`）和提示词，保存。
2. 在「BOT API」填好 AppID / AppSecret / 群 OpenID（发送结果需要）。
3. 打开 QQ 聊天 → 点右上角 `BOT` 胶囊 → 「识图」。
4. 页面提示「点一下聊天里的图片」时，点 QQ 里的一张已加载图片。
5. 浮层会显示图片副本；点「机器人识别」→ 视觉接口返回文本；点「发到 QQ 群」→ 机器人 API 发送。

实现细节：

- QQ 进程只负责把用户点选的 bitmap 通过 `ContentProvider` 写入模块 App 缓存；
  `API Key`、`AppSecret` 不进入 QQ 进程。
- `ImageRelayProvider` 只允许 `com.tencent.mobileqq` 的 UID 调用；其他应用请求会被拒绝。
- 图片只在用户手动点选时上传，不扫描聊天、不读取相册、不自动识别。
- 视觉接口是通用的 `/chat/completions` 协议；不绑定 OpenAI，国内兼容服务填对应 Base URL 即可。
- 如果接口较慢，识别在后台线程执行，不会卡住 QQ 聊天页。

---

## 5. 隐私与安全

- 只在 `com.tencent.mobileqq` 进程中运行；LSPosed 作用域外不会注入。
- 不读取 QQ 数据库、不保存聊天正文、不代发 QQ 消息。
- 浮层统计只存在内存；设置页配置在应用私有 SharedPreferences。
- AppSecret 目前以明文存放在应用私有目录（`allowBackup=false`），没有上传。
  如果要在不可信设备上使用，建议后续接 Android Keystore 加密。
- APK 只有 `INTERNET` 权限。
- 这是非官方模块，修改 UI 有被 QQ 风控识别为异常环境的可能；请自行评估账号风险。

---

## 6. 目录

```
qqbot-lsp/
├── AndroidManifest.xml           模块身份证 + 设置页 Activity
├── assets/xposed_init            LSPosed 入口类
├── META-INF/xposed/              module.prop / scope.list
├── res/                          图标、字符串、主题、作用域数组
├── src/top/aryun/qqbotlsp/
│   ├── MainActivity.java         原生设置页 + 机器人 API 调试
│   ├── data/BotApi.java          官方 API v2 最小客户端
│   ├── data/Prefs.java           私有配置
│   ├── data/VisionApi.java       OpenAI 兼容视觉接口
│   ├── data/RelayContract.java   QQ ↔ App 接口常量
│   ├── ImageRelayProvider.java   仅 QQ 可用的图片/识别/回发入口
│   ├── ui/Palette.java           动态取色 / 深浅色
│   ├── ui/Ui.java                原生控件工具
│   ├── ui/RoleSwitch.java        用户 / 机器人双段开关
│   ├── ui/ChatPreview.java       左右移动的消息预览（自绘）
│   ├── xposed/HookEntry.java     LSPosed 入口
│   ├── xposed/ChatHook.java      聊天页生命周期 / 返回键 hook
│   ├── xposed/BotOverlay.java    注入 QQ 的原生胶囊 + 底部浮层
│   └── xposed/ChatObserver.java  可见聊天元素类型统计
├── libs/api-82.jar               Xposed API 编译桩
└── build.sh                      无 Gradle 构建脚本
```

---

## 7. 已知限制

- 只识别类名包含 `ChatActivity` / `AIOActivity` 的聊天页；QQ 大版本改类名时要更新规则。
- 聊天元素统计依赖 QQ 内部使用 `RecyclerView` / `ListView`；若某个版本换成自绘列表，
  浮层仍可用，但统计可能为 0。
- 没有接入 WebSocket 网关，因此不主动接收 QQ 事件；API 卡片是请求/响应式测试。
- 不做 QQ 原生消息方向改写（原因见第 1 节）。
- 未在真机上做自动化 UI 测试；构建和 APK 静态校验已通过。
