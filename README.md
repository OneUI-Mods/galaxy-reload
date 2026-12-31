# Galaxy Reload

[**日本語**](README.md) · [English](README.en.md) · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

Galaxy Reload は、画面が ON でロック解除済みのときに SystemUI だけを再読み込みします。同じアプリに組み込まれた Vector フックが、認証情報やロック設定を変更せずに解除状態を引き継ぎます。

## 対応環境

- Android 16（API 36）以降の root 化済み Galaxy（`arm64-v8a`、`minSdk = 36`、`targetSdk = 37`）。Android の所有者ユーザーで使用してください。
- 必要なクラス、メソッド、フィールドの構造チェックを通過する SystemUI。
- libxposed API 102 に対応した Vector。

OS 更新後は、DexKit と実行時の照合で、解除状態の引き継ぎに必要なロック画面の処理を動的に特定します。SystemUI の互換性チェック結果はキャッシュされます。

## インストールと使い方

1. [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) または [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases) から署名済みの release APK をインストールします。更新時は同じ署名の APK を上書きインストールします。
2. Vector で Galaxy Reload を有効にし、対象に SystemUI を追加します。
3. 画面を ON にしてロックを解除し、Galaxy Reload の「再読み込み」タブで「root権限を確認」をタップします。root 管理アプリで権限を許可します。
4. 対応状況を確認し、「SystemUIを再読み込み」をタップします。

通常の再読み込みでは、ロック中・消灯中・強制認証が必要なときは解除状態の引き継ぎを拒否します。操作中にこれらの状態に変わった場合も引き継ぎを中止します。引き継ぎに失敗した場合は、手動でロックを解除してください。

## SystemUI のクラッシュ保護

`xposed-runtime-kit` による共通のクラッシュ保護は、SystemUI のクラッシュとフォアグラウンドでの応答停止（ANR）を **120 秒以内に合計 3 回** 検知すると、フックを自動停止します。Galaxy Reload 自身による意図的な再読み込みは数えません。また、ART のインライン最適化によるフック取りこぼしを防ぐため、共有のインライン展開解除（InlineDeoptimizer）も利用しています。

「再読み込み」タブの「保護状態を確認」で停止中かどうかを確認できます。再開するには「保護状態をリセット」をタップし、SystemUI を再読み込みします。モジュール、SystemUI、OS のいずれかを更新した場合も、次に SystemUI が起動すると停止が自動で解除されます。

## コマンドから使う

「コマンド」タブで「コマンドを準備」をタップすると、`/data/local/tmp/galaxy-reload` が作成されます。インストール済みの APK を参照するため、同じ署名で更新した後もそのまま使えます。

ADB から root 権限で状態を確認する例です。ほかの操作は末尾の `check` を表のコマンドに置き換えてください。

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| コマンド | 動作 |
| --- | --- |
| `check` | SystemUI を再読み込みせずに、通常の再読み込みが可能か確認します。 |
| `reload` | アプリと同じ事前確認を行い、解除状態を引き継いで SystemUI を再読み込みします。 |
| `reload-locked` | 解除要求を作らず、ロック画面を維持して SystemUI を再読み込みします。 |
| `guard-status` | 現在の SystemUI で監視とフックの稼働を確認できた場合だけ `GUARD_OK` を返します。 |
| `reset-guard` | クラッシュ履歴と自動停止を解除します。稼働中の監視は継続します。停止中のフックは SystemUI の再読み込みで再開します。 |

`check` の `SETUP` は APK の構造だけを確認した状態です。`reload` が 10 秒以内に完了しなかった場合、`RELOAD_TIMEOUT` は新しい SystemUI の起動を確認できなかったことを示します。`UNLOCK_NEEDED` は起動を確認できても解除状態の引き継ぎが完了しなかったことを示します。手動でロックを解除してください。

`reload-locked` は、Android の所有者ユーザーが端末の起動後に初回認証を済ませ、画面が ON でロック中のときだけ使えます。操作が拒否された場合は、表示された理由を確認し、条件を満たしてから再実行してください。

## 外観とライセンス画面

Material 3 のライトテーマとダークテーマに対応しています。「情報」タブの「Material You」で、壁紙に合わせたダイナミックカラーをオン・オフできます。オフの場合や非対応の端末では標準のブルーテーマを使います。

「情報」タブの「オープンソースライセンス」では、一覧と詳細を統一した全画面 UI で表示します。一覧でライブラリ名やライセンス名を検索し、詳細画面で本文をコピーできます。

## 対応言語

以下の全 10 言語に対応しています。

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Android 13 以降の端末では、OS の **「設定」→「アプリ」→「アプリの言語」** からアプリ単体の表示言語を変更できます（`android:localeConfig` 対応）。

## APK サイズとメモリ使用量

フックはメインの SystemUI プロセスにのみ常駐し、スクリーンショット処理などの補助プロセスからは即座に切り離されます。

release APK では R8 で DEX とリソースを縮小し、ネイティブライブラリを `arm64-v8a`、言語リソースを対応 10 ロケールに限定しています。これにより、APK サイズと SystemUI プロセスに常駐する DEX のメモリ使用量を削減します。

## 文字列の互換性

ライセンス検索とバージョン表示では、特殊な空白文字を含めて従来の互換仕様を維持しています。

## 開発者向け・ライセンス

- ビルド手順、内部構造、検証方法は[開発者向けガイド](docs/development.md)と[ビルド環境](docs/build-environment.md)を参照してください。
- 不具合は、端末名、OS と対象アプリのバージョン、再現手順を添えて [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues) に報告してください。
- アプリ本体のライセンスは [LICENSE](LICENSE)、依存ライブラリのライセンスはアプリ内または同梱の第三者ライセンスを参照してください。

Galaxy Reload は Samsung の公式アプリではありません。

[OneUI Mods のアプリ一覧](https://github.com/OneUI-Mods)

## 開発を応援する

このプロジェクトが役に立ったら、[GitHub Sponsors](https://github.com/sponsors/ryuya0124) で開発を応援していただけるとうれしいです。

[![開発を応援する](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
