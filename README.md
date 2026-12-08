# Galaxy Reload

[日本語](README.md) · [English](README.en.md)

画面ON・解除済みの状態からSystemUIを再読み込みします。同じアプリのVectorフックが、認証情報やロック設定を変更せずに解除状態を引き継ぎます。

## 対応環境

Android 16以降のGalaxyとrootが必要です。必要なSystemUIの構造を確認できる端末で動作し、OS更新後はDexKitと実行時照合でロック画面の引き継ぎ対象を動的に解決します。libxposed API 102対応のVectorで、Galaxy Reloadの対象にSystemUIを追加してください。メインのSystemUIプロセスのみに常駐し、スクリーンショット処理などの補助プロセスは即座に切り離します。

## 使い方

1. [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases)から署名済みrelease APKをインストールします。
2. VectorでGalaxy Reloadを有効にし、対象にSystemUIを追加します。アプリを開き、root管理アプリで権限を許可します。
3. 端末が点灯・解除済みであることを確認し、状態確認後に再読み込みします。

ロック中、消灯中、強制認証が必要な状態では引き継ぎません。操作中にその状態へ変わった場合も中止します。再読み込みの対象はSystemUIです。

## コマンドから使う

アプリの「コマンド」タブでコマンドを準備すると、ADBから次を実行できます。

```sh
adb shell su -c '/data/local/tmp/galaxy-reload check'
adb shell su -c '/data/local/tmp/galaxy-reload reload'
```

ロック画面を保持してSystemUIだけ読み込み直す場合は、rootから明示的に次を実行します。

```sh
adb shell su -c '/data/local/tmp/galaxy-reload reload-locked'
```

`reload-locked`は解除要求を作らず、ロック画面を維持します。画面ON・Android所有者ユーザー・再起動後の初回認証済みの場合だけ使えます。通常の`reload`の解除状態引き継ぎとは別の操作です。

`check`は状態確認、`reload`は再読み込みです。コマンドはインストール済みAPKを参照するため、同じ署名のアプリ更新後も利用できます。画面に拒否理由が表示された場合は、その状態を解消してから再実行してください。

## 開発者向け・ライセンス

ビルド、内部構造、検証方法は[開発者向けガイド](docs/development.md)に分けています。不具合報告は[Issues](https://github.com/OneUI-Mods/galaxy-reload/issues)へ、端末・OS・対象アプリの版と再現手順を添えてください。

本体のライセンスは[LICENSE](LICENSE)、依存ライブラリの表記はアプリ内または同梱の第三者ライセンスを参照してください。Samsungの公式アプリではありません。

[OneUI Modsのアプリ一覧](https://github.com/OneUI-Mods)

## 文字列の互換性

ライセンス一覧の検索・バージョン表示で、一部の空白文字の扱いを従来どおりに戻しました。

[Build environment / ビルド環境](docs/build-environment.md)
