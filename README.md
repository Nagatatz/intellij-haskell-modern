# Haskell Modern (IntelliJ plugin)

<!-- Plugin description -->
Modern Haskell support for IntelliJ IDEA, inspired by the archived IntelliJ-Haskell plugin and rebuilt on today's tooling:

- Haskell and Cabal file types with syntax highlighting, commenting and brace matching
- Haskell Language Server via the built-in IntelliJ LSP client: diagnostics, completion, navigation, rename, formatting (ormolu / fourmolu / stylish-haskell, cabal-gild / cabal-fmt), hlint code actions
- Works with local, WSL and Dev Container projects; HLS is detected from PATH or ghcup
- Hoogle tool window and *Search Hoogle* action (Alt+Shift+H) using the Hoogle JSON API, a custom Hoogle server, or a local `hoogle` CLI
- Quick Documentation from HLS, falling back to Hoogle with Hackage links when HLS has no docs
<!-- Plugin description end -->

## Hoogle のローカル検索

Settings → Languages & Frameworks → Haskell で CLI を選び、必要なら実行環境内の `hoogle` へのパスを指定します。信頼済みプロジェクトで Hoogle ウィンドウの **Update local index** を押すと、`hoogle generate --local` をバックグラウンドで実行します。完了後に Enter で検索し直してください。IDE の進捗表示から中止できます。10分を超えるとタイムアウトします。

## 要件
- IntelliJ IDEA 2026.1.4 以降（内蔵 LSP API が必要）
- `haskell-language-server`（ghcup 推奨：`ghcup install hls`）、cabal、GHC

## ビルドと配布物の検査

JDK 21 と Python 3（標準ライブラリのみ）を使用します。リポジトリのルートで実行してください。

```bash
./gradlew --no-daemon --max-workers=2 test buildPlugin verifyPlugin
python3 -B -m unittest discover -s scripts
python3 -B scripts/verify_zip.py
(cd build/distributions && sha256sum -c intellij-haskell-modern-0.1.0.zip.sha256)
```

ZIP 検査は `gradle.properties` の版とファイル名、アーカイブの整合性、JAR 内のプラグイン ID・版・HLS 実装クラスを確認します。配布 JAR の全クラス名・内容を Gradle の instrumentCode 出力と照合し、JDK の javap でクラスを読み取り、IDE への登録、LSP インターフェース、fileOpened の引数とクライアント起動の呼び出しも検査します。別の版の ZIP が残っていると停止します。必要なファイルを退避し、`./gradlew clean` を実行してから再試行してください。

[Verify plugin](https://github.com/Nagatatz/intellij-haskell-modern/actions/workflows/verify.yml) は PR、main、ワークフロー検証用の `ci/**` ブランチの更新ごとに同じ検査を実行します。成功した実行の `plugin-<commit SHA>` にインストール用 ZIP と SHA-256 ファイル、`reports-<commit SHA>` に生成済みのテスト・互換性レポートが入ります。成果物を展開し、上記のチェックサムをそのディレクトリで照合してください。IDE 実機での動作、署名、Marketplace 公開は別途確認します。

Settings → Plugins → ⚙ → Install Plugin from Disk… で `intellij-haskell-modern-0.1.0.zip` を選びます。

## 設定
Settings → Languages & Frameworks → Haskell

インレイヒントとコードレンズは個別に切り替えられます。切り替え時は HLS を再起動します。型シグネチャと `-- >>>` の評価には対応する HLS とコードレンズの有効化が必要です。eval は設定で無効にでき、追加 JSON の値があればそちらを優先します。信頼できるコードだけを評価してください。構造ビューと Navigate → Symbol は内蔵 LSP の応答を利用します。

設計は [docs/DESIGN.md](docs/DESIGN.md) を参照。

## Cabal の実行と REPL

信頼済みのプロジェクトで、実行環境の PATH または ghcup に `cabal` と GHC を用意します。

1. Run → Edit Configurations → ＋ → Haskell Cabal で `build`、`run`、`test`、`bench`、`repl` を選びます。
2. Start directory は IDE のプロジェクトルートからの相対パスで、空欄ならルートです。そこから上へ最も近い `cabal.project`、見つからなければ最も近い `*.cabal` のディレクトリを使います。IDE のプロジェクト外は探索しません。
3. Target に必要なら `exe:demo` などのコンポーネント、Arguments に `-- "hello world"` などの引数を入力します。シェルによる展開は行いません。Run コンソールで `src/Main.hs:3:5:` 形式のプロジェクト内の診断をクリックすると該当位置に移動します。

Tools → Haskell REPL → Start Cabal REPL は選択中のファイルがあるディレクトリから探索します。複数の候補がある場合は実行構成で `repl` と対象を指定してください。GHCi のプロンプトが出てから、Haskell エディタの右クリック → Haskell REPL で操作します。

- **Send Selection to REPL** は選択した式や宣言を `:{` と `:}` で囲んで送ります。
- **Load File in REPL** は保存した現在のファイルを `:load` します。
- **Show Type / Info in REPL** は選択した1行かカーソル位置の識別子を `:type` / `:info` に渡します。

送信先は同じプロジェクトで最後に起動した Cabal REPL です。終了後は明示的に起動し直してください。コンソールの直接入力と同様に、信頼できるコードのみを実行してください。
