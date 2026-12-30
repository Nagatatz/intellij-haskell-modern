# Haskell Modern (IntelliJ plugin)

## GitHub Release からのインストール

[0.2.0 プレビュー](https://github.com/Nagatatz/intellij-haskell-modern/releases/tag/v0.2.0) の `intellij-haskell-modern-0.2.0.zip` と `.zip.sha256` を同じフォルダに保存し、そこで `sha256sum -c intellij-haskell-modern-0.2.0.zip.sha256` を実行します。`OK` を確認してから Settings → Plugins → ⚙ → Install Plugin from Disk… で ZIP を選びます。

署名と Marketplace 公開は未実施です。検証対象は IntelliJ IDEA 2026.2.3 です。実機検証の範囲は [リリースノート](docs/releases/v0.2.0.md) を参照してください。

<!-- Plugin description -->
Modern Haskell support for IntelliJ IDEA, inspired by the archived IntelliJ-Haskell plugin and rebuilt on today's tooling:

- Haskell and Cabal file types with syntax highlighting, commenting and brace matching
- Haskell Language Server via the built-in IntelliJ LSP client: diagnostics, completion, navigation, rename, formatting (ormolu / fourmolu / stylish-haskell, cabal-gild / cabal-fmt), hlint code actions
- HLS detection via PATH or ghcup. WSL and Dev Container paths still need end-to-end testing.
- Cabal run configurations, GHC error links, interactive REPL actions and toolchain diagnostics
- Cabal and pragma completion, plus Haskell live templates
- Hoogle tool window and *Search Hoogle* action (Alt+Shift+H) using the Hoogle JSON API, a custom Hoogle server, or a local `hoogle` CLI
- Quick Documentation from HLS, falling back to Hoogle with Hackage links when HLS has no docs
<!-- Plugin description end -->

## Hoogle のローカル検索

Settings → Languages & Frameworks → Haskell で CLI を選び、必要なら実行環境内の `hoogle` へのパスを指定します。信頼済みプロジェクトで Hoogle ウィンドウの **Update local index** を押すと、`hoogle generate --local` をバックグラウンドで実行します。完了後に Enter で検索し直してください。IDE の進捗表示から中止できます。10分を超えるとタイムアウトします。

## 要件
- IntelliJ IDEA 2026.1.4 以降（内蔵 LSP API が必要）
- `haskell-language-server`（ghcup 推奨：`ghcup install hls`）、cabal、GHC

## 編集支援と診断

- `.cabal` ではパッケージ直下、コンポーネント、`flag`、`custom-setup` などのセクションに応じてフィールドを補完します。`library` の次の行で `  build-dep` に続けて基本補完を実行すると `build-depends: ` を入力できます。`cabal.project` と `cabal.project.local` でもプロジェクト用の候補を表示します。インデントを使う通常の記法を対象とし、波括弧形式や全フィールドの網羅には対応していません。
- Haskell の `{-# LANGUAGE ... #-}`、`{-# OPTIONS_GHC ... #-}` でよく使う拡張とオプションを基本補完できます。候補はプラグイン同梱の一覧で、使用中の GHC の対応状況は別途確認してください。
- Haskell ソースで `hsmod`、`hsinst`、`hslang` と入力して Tab キーを押すと、モジュール宣言、インスタンス宣言、LANGUAGE プラグマのひな形を展開できます。
- 信頼済みプロジェクトで Tools → Check Haskell Toolchain を実行すると GHC、Cabal、HLS のパスとバージョンが表示されます。HLS が `haskell-language-server-wrapper` の場合は `--probe-tools` も実行します。各コマンドは10秒でタイムアウトします。診断結果を共有する前にローカルのパスなどを確認してください。

## ローカルの Hackage 索引と依存追加

1. Tools → **Load Local Hackage Index** で、Cabal のキャッシュにある `hackage.haskell.org/01-index.tar` または `00-index.tar` を選びます。必要なら事前に端末で `cabal update` を実行します。読み込みと検索に通信は不要です。プロジェクトを閉じた後や更新時は選び直します。
2. `.cabal` の `build-depends: base, aes` などで基本補完を実行すると、前方一致するパッケージ名と索引内の最新版が表示されます。
3. コンポーネントの見出しか本文にカーソルを置き、Tools → **Add Hackage Dependency** で名前の先頭を入力します。候補は先頭100件です。選択すると `text >= 2.1.2 && < 2.2` のような範囲を直接の `build-depends` に挿入します。Undo で戻せます。最新版がプロジェクトの依存制約や GHC に合うかは Cabal で確認してください。

空行やコメント行からは追加できません。空白インデントを対象とし、タブや波括弧を含むファイル、共有の `common` とそれを import したコンポーネント、同じ依存が条件節を含めて存在する場合などは自動追加を行いません。

### 外部ライブラリのソースを開く

HLS が依存の定義を解決できる場合は、通常の定義移動を使います。ローカルの信頼済みプロジェクトでソースを別途取得する場合は、索引を読み込んで Tools → **Download Hackage Sources** を選び、パッケージと保存先を指定してください。索引の最新版を `cabal get` で取得し、新しい `hackage-…` フォルダから開くファイルを選べます。ネットワークを使用する場合があります。取得先は毎回作成し、中断・失敗した場合も削除しません。プロジェクトの依存設定や HLS の索引は変更しません。

## ビルドと配布物の検査

JDK 21 と Python 3（標準ライブラリのみ）を使用します。リポジトリのルートで実行してください。

```bash
./gradlew --no-daemon --max-workers=2 test buildPlugin verifyPlugin
python3 -B -m unittest discover -s scripts
python3 -B scripts/verify_zip.py
(cd build/distributions && sha256sum -c intellij-haskell-modern-0.2.0.zip.sha256)
```

ZIP 検査は `gradle.properties` の版とファイル名、アーカイブの整合性、JAR 内のプラグイン ID・版・HLS 実装クラスを確認します。配布 JAR の全クラス名・内容を Gradle の instrumentCode 出力と照合し、JDK の javap でクラスを読み取り、IDE への登録、LSP インターフェース、fileOpened の引数とクライアント起動の呼び出しも検査します。別の版の ZIP が残っていると停止します。必要なファイルを退避し、`./gradlew clean` を実行してから再試行してください。

[Verify plugin](https://github.com/Nagatatz/intellij-haskell-modern/actions/workflows/verify.yml) は PR、main、ワークフロー検証用の `ci/**` ブランチの更新ごとに同じ検査を実行します。成功した実行の `plugin-<commit SHA>` にインストール用 ZIP と SHA-256 ファイル、`reports-<commit SHA>` に生成済みのテスト・互換性レポートが入ります。成果物を展開し、上記のチェックサムをそのディレクトリで照合してください。署名と Marketplace 公開は別途確認します。

同じ CI の `ui` ジョブは Linux の Xvfb 上で Starter からビルドした ZIP を IDEA にインストールし、Driver で Haskell 設定画面を開き、サンプルの `Main.hs` を編集して読み戻し、IDE を停止します。`ui-<commit SHA>` の `build/test-results/testUi/TEST-HaskellUiTest.xml` に各段階の記録があります。Linux で再現するには `xvfb-run -a -s '-screen 0 1920x1080x24' ./gradlew --no-daemon --max-workers=2 testUi` を使います。この検査は HLS との通信や WSL・Dev Container 接続を対象に含みません。

WSL と Dev Container で HLS の起動先、診断、定義移動を確認するには[経路別の試験手順](docs/hls-route.md)を参照してください。同じプロジェクトを使う Linux ローカルの自動試験は `python3 -B scripts/check_hls_route.py test` で実行できます。

実 HLS を使った型ヒントと eval の試験は明示的に有効にします。Linux で Xvfb、GHC 9.10.3 と、それに対応する HLS 2.14.0.0 の wrapper を PATH に用意してください。テスト専用の中継スクリプトで新しいサーバの応答を待ち、表示が安定したことを確かめます。新しい一時プロジェクトで設定を個別に切り替え、信頼済みの固定例 `40 + 2` を評価して保存します。さらに、参照先を編集して利用側の行内型が更新されることを確認します。

```bash
python3 -B scripts/check_hls_hints.py
```

### メンテナー向けの配布手順

版と CHANGELOG、`docs/releases/v<版>.md` を更新し、main の Verify plugin が成功してから、クリーンな同一コミット上で GitHub CLI、JDK 21、Python 3、sha256sum を使います。

1. `scripts/release.sh` で main の SHA、push 実行の成功、成果物名、ZIP の版と SHA-256 を検査します。この段階で GitHub への書き込みはありません。
2. `scripts/release.sh --publish` でもう一度検査し、新規タグと GitHub のプレリリースを作成します。既存タグは上書きしません。配布後にタグの SHA と再ダウンロードした2ファイルを照合します。途中で止まった場合は該当タグと Release の状態を調べてください。

## 設定
Settings → Languages & Frameworks → Haskell

開発版では Haskell ファイルで HLS の名称変更とセマンティックトークンを利用できます。この修正は配布済みの 0.2.0 プレビューには含まれていません。
**Enable semantic highlighting** を切り替えると HLS が再起動します。オフでもレキサによる色分けと名称変更は利用できます。再びオンにしたとき、開いているファイルでは次の編集まで HLS の色分けが反映されないことがあります。

### 型ヒントと eval

開発版では `let localValue = 42 :: Int in localValue` の最初の `localValue` の直後に、HLS が推論した `:: Int` を表示します。ヒントはソースに書き込まれません。

- **Show inlay hints** で行内表示を切り替えます。IDE のインレイヒントも有効にしてください。対象はファイルの先頭から最大32個の単純な `let 名前 = 式` です。明示的な型宣言、引数付き関数、パターン束縛は対象外です。HLS から名前に一致する1行の型が得られない場合は表示を省きます。
- **Show HLS code lenses** でトップレベルの型シグネチャや評価リンクを切り替えます。行内ヒントとコードレンズの設定を変更すると HLS が再起動します。
- **Enable the HLS eval plugin** とコードレンズを有効にし、`-- >>> 40 + 2` の上の **Evaluate** をクリックすると次の行に `-- 42` が入ります。信頼できるコードだけを評価してください。追加の HLS 設定 JSON で eval を指定した場合はその値が優先されます。コードレンズが有効なときに、この優先順位を反映した eval 設定が変わると、HLS を再起動して開いているファイルの評価リンクを更新します。

構造ビューと Navigate → Symbol は内蔵 LSP の応答を利用します。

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

### テスト結果と GHC の照合

- Haskell Cabal の `test` は表示指定がないときに `--test-show-details=always` を追加します。終了後、標準の hspec（specdoc）と tasty の集計が読み取れたスイートをコンソール横に表示します。失敗位置がプロジェクト内で解決できればダブルクリックまたは Enter で開きます。tasty の行番号だけの位置は行頭に移動します。
- コンソールは常に残ります。先頭200万文字内で完結するスイートが対象です。並列実行で出力が混在する場合は `-j1` を試してください。独自フォーマッタ、詳細の省略、テスト自体が出力するログなどにより、階層や件数を判別できない場合があります。
- Check Haskell Toolchain は wrapper の `--probe-tools` が報告したプロジェクトの GHC に対して、版付きサーバ、汎用サーバの順に探索し、選択したサーバの `--version` と比較します。wrapper 自身の GHC は判定に使いません。プロジェクト直下での確認です。直接指定したサーバ、異なる作業ディレクトリや追加引数による選択、版の情報が不足した場合は実際の起動ログを確認してください。
