# Galaxy Reload

[日本語](README.md) · [**English**](README.en.md) · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

Galaxy Reload reloads only SystemUI while the screen is on and the device is unlocked. The app’s built-in Vector hook preserves the unlocked session without changing credentials or lock settings.

## Requirements

- A rooted Galaxy running Android 16 (API 36) or later (`arm64-v8a`, `minSdk = 36`, `targetSdk = 37`). Use the Android owner account.
- A SystemUI build that passes the structural checks for the required classes, methods, and fields.
- Vector with support for libxposed API 102.

After an OS update, Galaxy Reload uses DexKit and runtime checks to dynamically identify the lock screen code needed to preserve the unlocked session. It caches the SystemUI compatibility check result.

## Installation and usage

1. Install the signed release APK from [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases). To update, install an APK with the same signature over the existing app.
2. Enable Galaxy Reload in Vector and add SystemUI to its scope.
3. Turn on the screen, unlock the device, and tap **Check root access** on the **Reload** tab in Galaxy Reload. Grant access in your root manager.
4. Check compatibility, then tap **Reload SystemUI**.

During a normal reload, Galaxy Reload refuses to carry over the unlocked session if the device is locked, the screen is off, or strong authentication is required. If any of these conditions arise during the operation, Galaxy Reload cancels the handoff. If the handoff fails, unlock the device manually.

## SystemUI crash protection

Shared crash protection powered by `xposed-runtime-kit` automatically pauses Galaxy Reload’s hooks after **3 incidents within 120 seconds**, counting both SystemUI crashes and foreground “Application Not Responding” (ANR) events. Intentional reloads initiated by Galaxy Reload do not count. The module also uses the shared `InlineDeoptimizer` to avoid missed hooks caused by ART method inlining.

On the **Reload** tab, tap **Check protection status** to see whether the hooks are paused. To resume, tap **Reset protection state**, then reload SystemUI. Updating the module, SystemUI, or the OS also clears the pause automatically the next time SystemUI starts.

## Command-line use

On the **Commands** tab, tap **Prepare command** to create `/data/local/tmp/galaxy-reload`. The command uses the installed APK, so it continues to work after updates signed with the same key.

To check readiness as root over ADB, run the following command. For other operations, replace the final `check` with a command from the table.

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| Command | Action |
| --- | --- |
| `check` | Check whether a normal reload is possible without reloading SystemUI. |
| `reload` | Run the same checks as the app and reload SystemUI while preserving the unlocked session. |
| `reload-locked` | Reload SystemUI while keeping the lock screen in place, without creating an unlock request. |
| `guard-status` | Returns `GUARD_OK` only when monitoring and hooks are confirmed in the current SystemUI process. |
| `reset-guard` | Clear crash history and lift any pause. Active monitoring continues. Reload SystemUI to resume paused hooks. |

`SETUP` from `check` confirms only the APK structure. If `reload` times out after 10 seconds, `RELOAD_TIMEOUT` means the new SystemUI process could not be confirmed. `UNLOCK_NEEDED` means the new process started but the handoff did not complete. In that case, unlock manually.

`reload-locked` requires the Android owner to have authenticated at least once since boot, with the screen now on and the device locked. If an operation is refused, check the reason shown and resolve it before retrying.

## Appearance and license viewer

The app supports Material 3 light and dark themes. On the **About** tab, toggle **Material You** to turn wallpaper-based dynamic colors on or off. The standard blue theme applies when the option is off or unavailable.

Open **Open-source licenses** on the **About** tab to view the list and details in a unified full-screen interface. Search the list by library or license name, then copy the license text from the details screen.

## Supported languages

The app supports all 10 languages below:

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

On Android 13 and later, you can set a per-app language in Android **Settings → Apps → App languages** (`android:localeConfig`).

## APK size and memory usage

The hook stays active only in the main SystemUI process. It immediately detaches from helper processes, including those that handle screenshots.

The release APK uses R8 to shrink DEX code and resources. It includes native libraries only for `arm64-v8a` and language resources only for the 10 supported locales. These optimizations reduce APK size and the memory used by resident DEX code in the SystemUI process.

## String compatibility

License search and version display preserve backward-compatible handling of special whitespace characters.

## Development and licenses

- See the [developer guide (Japanese)](docs/development.md) and [build environment](docs/build-environment.md) for build instructions, architecture, and verification methods.
- Report problems through [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues). Include the device model, OS and target app versions, and steps to reproduce.
- See [LICENSE](LICENSE) for the app’s license and the in-app or bundled third-party notices for dependency licenses.

Galaxy Reload is not an official Samsung app.

[OneUI Mods app catalog](https://github.com/OneUI-Mods)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
