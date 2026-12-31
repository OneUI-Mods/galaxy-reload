# Galaxy Reload

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [**简体中文**](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Reload 可在屏幕点亮且已解锁的状态下仅重新加载 SystemUI。应用内置的 Vector Hook 会在不修改认证信息或锁屏设置的情况下无缝延续解锁状态。

## 运行环境

- 运行 Android 16（API 36）及以上版本的已 Root Galaxy 设备（`arm64-v8a`，`minSdk = 36`，`targetSdk = 37`），需在 Android 机主用户下使用。
- 通过所需类、方法与字段结构检查的 SystemUI。
- 支持 libxposed API 102 的 Vector。

系统更新后，Galaxy Reload 会结合 DexKit 与运行时校验动态定位延续解锁状态所需的锁屏逻辑，并缓存 SystemUI 兼容性检查结果。

## 安装与使用

1. 从 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases) 安装已签名的正式版 APK。更新时请使用相同签名的 APK 覆盖安装。
2. 在 Vector 中启用 Galaxy Reload，并将 SystemUI 加入作用域。
3. 点亮屏幕并解锁设备，在 Galaxy Reload 的**重载**标签页点击**检查 root 权限**，并在 root 管理应用中授予权限。
4. 确认兼容性状态后，点击**重新加载 SystemUI**。

正常重载时，如果设备处于锁屏、熄屏或需要强认证状态，将拒绝延续解锁状态；若在操作途中变为上述状态也会中止交接。如交接失败，请手动解锁设备。

## SystemUI 崩溃保护

基于 `xposed-runtime-kit` 的共享崩溃保护在 **120 秒内累计检测到 3 次** SystemUI 崩溃或前台无响应（ANR）时，会自动暂停 Hook；由 Galaxy Reload 主动触发的重载不计入次数。模块同时使用共享 `InlineDeoptimizer` 以减少 ART 方法内联导致的 Hook 漏触发问题。

可在**重载**标签页点击**检查保护状态**查看是否处于暂停状态；点击**重置保护状态**并重新加载 SystemUI 即可恢复。更新模块、SystemUI 或系统后，下次 SystemUI 启动时也会自动解除暂停。

## 命令行用法

在**命令**标签页点击**准备命令**即可生成 `/data/local/tmp/galaxy-reload`。该命令直接调用已安装的 APK，因此使用相同签名更新后无需重新生成。

以下示例通过 ADB 以 root 权限检查就绪状态；执行其他操作时，请将末尾的 `check` 替换为下表中的命令。

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| 命令 | 说明 |
| --- | --- |
| `check` | 在不重载 SystemUI 的前提下检查是否可执行常规重载。 |
| `reload` | 执行与应用相同的预检查，并保持解锁状态重载 SystemUI。 |
| `reload-locked` | 不创建解锁请求，在保持锁屏状态下重载 SystemUI。 |
| `guard-status` | 仅在当前 SystemUI 进程中确认监控与 Hook 正常运行时返回 `GUARD_OK`。 |
| `reset-guard` | 清除崩溃记录并解除自动暂停；运行中的监控会继续，已暂停的 Hook 在下次重载 SystemUI 后恢复。 |

`check` 返回 `SETUP` 表示仅完成了 APK 结构检查。若 `reload` 在 10 秒内未完成，`RELOAD_TIMEOUT` 表示未能确认新 SystemUI 进程启动；`UNLOCK_NEEDED` 表示新进程已启动但解锁状态交接未完成，此时请手动解锁。

`reload-locked` 仅在机主用户开机后已完成首次认证、且当前亮屏锁屏时可用。若操作被拒绝，请查看提示原因并在满足条件后重试。

## 外观与许可界面

支持 Material 3 浅色与深色主题。在**关于**标签页可开关 **Material You** 动态取色；关闭或设备不支持时使用标准蓝色主题。

在**关于**标签页打开**开源许可**，可在统一的全屏界面按库名或协议名搜索并复制许可全文。

## 支持语言

本应用支持以下全部 10 种语言：

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

在 Android 13 及以上设备上，可通过系统**设置 → 应用 → 应用语言**为本应用单独指定语言（支持 `android:localeConfig`）。

## APK 体积与内存占用

Hook 仅常驻主 SystemUI 进程，遇到截图处理等辅助进程会立即分离。

正式版 APK 通过 R8 压缩 DEX 与资源，仅包含 `arm64-v8a` 原生库与所支持的 10 种语言资源，从而减小 APK 体积并降低 SystemUI 进程中常驻 DEX 的内存占用。

## 字符兼容性

在许可搜索与版本显示中保持对特殊空白字符的兼容处理。

## 开发与许可协议

- 构建步骤、内部架构与验证方法请参阅[开发者指南（日语）](development.md)和[构建环境](build-environment.md)。
- 反馈问题请前往 [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues)，并附上设备型号、系统与目标应用版本及复现步骤。
- 应用本体许可协议见 [LICENSE](../LICENSE)，依赖库许可请在应用内或随附第三方声明中查看。

Galaxy Reload 并非 Samsung 官方应用。

[OneUI Mods 应用目录](https://github.com/OneUI-Mods)

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
