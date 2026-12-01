# QQBotBridge

QQ 机器人桥 —— 一个 LSPosed 模块，让你在 QQ 里直接以「官方机器人」身份收发消息。

当前版本：**10.4.0**

## 功能

| 功能 | 说明 |
|---|---|
| 身份切换 | 悬浮球 `AdminChat` / `BotChat` 一键切换 |
| 代发消息 | 切到 BotChat 后，在 QQ 输入框发的消息由官方机器人发出 |
| 绑定群 openid | 一键获取当前群号，自动匹配机器人群索引里的 openid |
| 机器人群 | 网关收到事件的群，带群名显示（走 `IKernelGroupService.getGroupList` 缓存） |
| 全部消息撤回 | 半屏面板，右上角「删除所有」「关闭」 |
| 长按消息面板 | 引用消息 / 机器人 @ / @全体成员 / 机器人撤回 |
| 多功能发送 | ARK 23 / ARK 24 / ARK 37 / mqqapi 卡片 |

## 编译

### 本地编译

```bash
./build.sh
```

依赖：

- JDK 17
- Android SDK（`platforms;android-36`、`build-tools;36.0.0`）
- 环境变量 `ANDROID_HOME` 指向 SDK 根目录

产物：`out/QQBotBridge-10.4.0.apk`

### GitHub Actions

推送到 `main` 或手动触发 workflow，会自动编译并把 APK 上传为构建产物。

打 `v*` 标签会额外建一个 Release 并附上 APK。

## 目录结构

```
src/            Java 源码
  top/aryun/qqbotlsp/
    xposed/     QQ 进程内的 hook 与悬浮窗
    data/       机器人 API、配置、事件索引
    ui/         自绘控件（Sheet / ChipFab / RoleSwitch）
    MainActivity.java
libs/           依赖 jar（xposed api、dexkit、okhttp、kotlin-stdlib）
  jni/          libdexkit.so
res/            资源
assets/         xposed_init
build.sh        无 Gradle 构建脚本
```

## 使用前提

1. 手机已 Root 并装好 **LSPosed**
2. 在 LSPosed 里启用本模块，作用域勾选 **QQ**
3. 打开模块 App，填 **AppID / AppSecret**（QQ 开放平台 → 机器人）
4. 进群后在悬浮窗点「绑定此群 openid」

## 已测试环境

- Redmi K80 / Android 16 (API 36)
- QQ 9.3.75
- LSPosed 最新版

## 已知限制

- 引用别人发的消息：平台只接受 `REFIDX`，QQ 侧拿不到时改用 Markdown 引用块展示原文
- 群名只在「你也在这个群」时能显示（`group_openid` 和群号没有换算关系）
- ARK 卡片需要平台开通权限

## 免责声明

仅供学习与研究使用。使用本模块产生的任何后果由使用者自行承担。
