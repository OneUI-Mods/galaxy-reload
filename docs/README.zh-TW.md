# Galaxy Reload

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [**繁體中文**](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Reload 可於螢幕亮起且已解鎖時僅重新載入 SystemUI。應用程式內建的 Vector Hook 會在不修改認證資訊或鎖定設定的情況下銜接已解鎖狀態。

## 系統需求

- 執行 Android 16（API 36）以上的已 Root Galaxy 裝置（`arm64-v8a`，`minSdk = 36`，`targetSdk = 37`），請使用 Android 擁有者帳戶。
- 通過必要類別、方法與欄位結構檢查的 SystemUI。
- 支援 libxposed API 102 的 Vector。

系統更新後，Galaxy Reload 會透過 DexKit 與執行時期比對動態定位銜接解鎖狀態所需的鎖定畫面處理邏輯，並快取 SystemUI 相容性檢查結果。

## 安裝與使用方式

1. 從 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases) 安裝已簽署的正式版 APK；更新時請以相同簽章 APK 覆蓋安裝。
2. 於 Vector 啟用 Galaxy Reload，並將 SystemUI 加入作用範圍。
3. 開啟螢幕並解鎖裝置，於 Galaxy Reload 的**重新載入**分頁點擊**檢查 root 權限**，並在 root 管理工具中授予權限。
4. 確認相容狀態後，點擊**重新載入 SystemUI**。

一般重新載入期間，若處於鎖定、螢幕關閉或需要強制驗證狀態，將拒絕銜接解鎖狀態；操作途中進入上述狀態也會中止交接。若交接失敗，請手動解鎖裝置。

## SystemUI 當機保護

基於 `xposed-runtime-kit` 的共用當機保護若於 **120 秒內累計偵測到 3 次** SystemUI 當機或前景無回應（ANR），會自動暫停 Hook；由 Galaxy Reload 主動觸發的重新載入不計入次數。模組同時使用共用 `InlineDeoptimizer` 以避免 ART 方法內嵌造成的 Hook 漏觸發。

於**重新載入**分頁點擊**檢查保護狀態**可檢視是否已暫停；點擊**重設保護狀態**後重新載入 SystemUI 即可恢復。更新模組、SystemUI 或系統後，下次 SystemUI 啟動時也會自動解除暫停。

## 透過指令列使用

於**指令**分頁點擊**準備指令**即可建立 `/data/local/tmp/galaxy-reload`。指令會直接參考已安裝的 APK，因此以相同簽章更新後仍可繼續使用。

以下為透過 ADB 以 root 權限檢查狀態的範例；執行其他操作時請將結尾的 `check` 替換為下表指令。

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| 指令 | 說明 |
| --- | --- |
| `check` | 在不重新載入 SystemUI 的情況下檢查是否可執行一般重新載入。 |
| `reload` | 執行與應用程式相同的前置檢查，並延續解鎖狀態重新載入 SystemUI。 |
| `reload-locked` | 不建立解鎖要求，維持鎖定畫面並重新載入 SystemUI。 |
| `guard-status` | 僅於目前 SystemUI 處理程序中確認監控與 Hook 正常運作時回傳 `GUARD_OK`。 |
| `reset-guard` | 清除當機紀錄與自動暫停狀態；運作中的監控會持續，已暫停的 Hook 將於下次重新載入 SystemUI 後恢復。 |

`check` 回傳 `SETUP` 表示僅確認了 APK 結構。若 `reload` 於 10 秒內未完成，`RELOAD_TIMEOUT` 代表未能確認新的 SystemUI 啟動，`UNLOCK_NEEDED` 代表已啟動但未完成解鎖銜接，請手動解鎖。

`reload-locked` 僅限擁有者使用者於開機後完成首次驗證、且螢幕亮起並處於鎖定狀態時使用。若操作遭拒，請查看顯示原因並符合條件後再試。

## 外觀與授權畫面

支援 Material 3 淺色與深色主題。於**關於**分頁可開關 **Material You** 動態色彩；關閉或不支援時使用標準藍色主題。

於**關於**分頁開啟**開放原始碼授權**，可在統一全螢幕介面中搜尋函式庫或授權名稱並複製全文。

## 支援語言

支援以下全部 10 種語言：

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

在 Android 13 以上裝置中，可透過系統**設定 → 應用程式 → 應用程式語言**單獨指定顯示語言（支援 `android:localeConfig`）。

## APK 大小與記憶體用量

Hook 僅常駐於主 SystemUI 處理程序，遇到截圖處理等輔助處理程序時會立即分離。

正式版 APK 透過 R8 縮減 DEX 與資源，僅收錄 `arm64-v8a` 原生函式庫與支援的 10 種語言資源，減少 APK 大小與 SystemUI 處理程序中常駐 DEX 的記憶體佔用。

## 字串相容性

授權搜尋與版本顯示維持對特殊空白字元的既有相容處理。

## 開發者資訊與授權

- 建置步驟、內部架構與驗證方法請參閱[開發者指南（日文）](development.md)與[建置環境](build-environment.md)。
- 問題請附上裝置型號、OS 與目標應用程式版本及重現步驟，回報至 [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues)。
- 應用程式本體授權見 [LICENSE](../LICENSE)，相依函式庫授權請參閱應用程式內或隨附之第三方聲明。

Galaxy Reload 並非 Samsung 官方應用程式。

[OneUI Mods 應用程式目錄](https://github.com/OneUI-Mods)

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
