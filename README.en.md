# Galaxy Reload

[日本語](README.md) · English

Reloads SystemUI while the screen is on and the phone is already unlocked. The app's own Vector hook carries that unlocked session through the reload without changing credentials or lock settings.

## Requirements

Requires a rooted Galaxy on Android 16 or later whose SystemUI passes the required structure checks. After firmware updates, unlock-handoff targets are resolved dynamically with DexKit and runtime checks. In Vector with libxposed API 102, enable Galaxy Reload for SystemUI. The module stays attached only to the main SystemUI process and immediately detaches non-target helper processes (such as screenshot helpers).

## Usage

1. Install the signed release APK from [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases).
2. Enable Galaxy Reload in Vector and add SystemUI to its scope. Open the app and grant permission in your root manager.
3. Confirm that the display is on and unlocked, check status, then reload.

Unlock-state handoff is refused while locked, screen-off, or requiring strong authentication. If the state changes during the operation, it is canceled. Only SystemUI is reloaded.

## Command-line use

Prepare commands in the app's **Commands** tab, then run from ADB:

```sh
adb shell su -c '/data/local/tmp/galaxy-reload check'
adb shell su -c '/data/local/tmp/galaxy-reload reload'
```

To reload only SystemUI while preserving the lock screen, explicitly run as root:

```sh
adb shell su -c '/data/local/tmp/galaxy-reload reload-locked'
```

`reload-locked` creates no unlock request and keeps the lock screen. It requires the screen to be on, the Android owner user, and completion of the first authentication since boot. This is separate from normal `reload` with unlock-state handoff.

`check` checks state; `reload` performs the reload. The command references the installed APK, so it remains usable after same-signature app updates. If a refusal reason is shown, resolve that condition before retrying.

## Development and licenses

Build instructions, architecture, and verification are in the [developer guide (Japanese)](docs/development.md). Report problems through [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues), including device, OS and target-app versions, and reproduction steps.

See [LICENSE](LICENSE) for the app's license and the in-app or bundled third-party notices for dependencies. This is not an official Samsung app.

[OneUI Mods app catalog](https://github.com/OneUI-Mods)

## String compatibility

The previous handling of certain whitespace in license search and version display has been restored.

[Build environment / ビルド環境](docs/build-environment.md)
