# Cabal の引数とテスト結果の検証

[Issue #33](https://github.com/Nagatatz/intellij-haskell-modern/issues/33) の対象は
`CabalCommand.arguments` と `CabalResults.parse`。JDK 21 と既存の JUnit 4 を使い、リポジトリ直下で実行する。

```sh
heavy ./gradlew --max-workers=1 --no-parallel test \
  --tests '*Cabal*ContractTest' --tests '*CabalRunTest' --tests '*CabalResultsTest'
```

新規作業ディレクトリでは IDEA の配布情報も解決するため、最初はオンラインで実行する。新規の 2 クラスは各 3 テスト。
失敗時には `build/test-results/test/TEST-*.xml` のメソッド名と入力を確認する。
生成例はリポジトリの Kotlin バージョンで seed と 0 始まりの index を固定して再実行する。

## 引数の有限モデル

[CabalArgumentsContractTest](../src/test/kotlin/io/github/nagatatz/haskellmodern/CabalArgumentsContractTest.kt)
の `firstDecisiveArgumentControlsTheDefault` は、次の 5 記号で長さ 0〜4 の全列をたどる。
各記号は引用やエスケープを含まない 1 個または 2 個の引数を表す。

| 未決定の状態で読む記号 | 遷移先 |
|---|---|
| `--` | 既定 |
| `--test-show-details=direct` | 明示 |
| `--show-details never` | 明示 |
| `--show-details-extra=always` | 未決定 |
| `--test-options=--test-show-details=never` | 未決定 |

初期状態は未決定。既定と明示は以後どの記号でも変化しない。
未決定のまま末尾に達した場合も既定を使う。これにより最初の区切りより前の明示指定だけが既定値を抑える。
各接頭列で、コマンド名、空白を除いたターゲット、必要な場合だけ付く `--test-show-details=always`、
元の全引数を順に照合する。既定値を付けるのは `test` だけ。
1 + 5 + 25 + 125 + 625 = 781 列 × 5 コマンドの有界検査であり、任意長や Cabal CLI の受理は保証しない。

`appendingProgramArgumentsCannotChangeCabalOptions` は seed `33001` の 256 例で
`--` の後に引用したパス、空白、Unicode、同名オプション、別の区切りを並べ替えて追加する。
追加前の結果に区切りと元の各要素を連結したものが、追加後の結果と一致することを要求する。
別途、ターゲットの空白、先頭のハイフン、トリムで消える端の改行と内部の改行を区別する。

## 解析結果の差分と境界

[CabalResultsContractTest](../src/test/kotlin/io/github/nagatatz/haskellmodern/CabalResultsContractTest.kt)
の `bothReportersRecoverTheOriginalCasesAndLocations` は seed `33002` で 128 組を生成する。
各組は 4〜11 件、1 グループ 1〜3 件で、成功・保留と異なる位置を持つ失敗 2 件以上を含む。
期待する `CabalResult` の列から、番号付きの失敗詳細を末尾に持つ Hspec と各失敗の直下に位置を持つ tasty のログを別々に作る。
両方の解析結果について、パス、名前、結果、位置、順序を生成元の列と突き合わせる。
さらに、Hspec の参照番号と詳細を対で振り直す場合と、末尾のない tasty を Hspec の前に置く場合も同じ列を要求する。
PASS と FAIL それぞれで、終了行の名前が一致するときだけ途中のスイートが確定することも検査する。

`limitsDiscardOnlyTheOversizedSuite` は正常な 2 スイートの間に対象を挟む。
各上限の直前と上限では 3 スイート、直後では前後の 2 スイートの結果だけが残る。

| 対象 | 入力 | 数え方 |
|---|---|---|
| 行長 | 8191 / 8192 / 8193 | 補助平面文字と `: OK` を含む本文 1 行の UTF-16 コード単位数 |
| 本文行数 | 49999 / 50000 / 50001 | 空でない補助行、結果 1 行、集計 1 行。開始行と終了行は除く |
| 階層 | 63 / 64 / 65 | 葉の祖先グループ数。スイート名は除く |

合成ログを対象とする。番号の振り直しは参照の検査用の変換である。
実際のレポーターが生成する全形式、混在して並行出力されるログ、シェル、実 IDE・HLS の動作は対象外。

## 実装変異の再現

対象コミットを `git archive HEAD` で空の作業用ディレクトリに展開し、無変更で上の検査を通す。
下表の置換を 1 件だけ適用し、同じディレクトリで次のコマンドを実行する。
`class` は M1〜M3 で `CabalArgumentsContractTest`、M4〜M10 で `CabalResultsContractTest`。
`method` は次の表から選ぶ。

| 変異 | method |
|---|---|
| M1 | `appendingProgramArgumentsCannotChangeCabalOptions` |
| M2 | `firstDecisiveArgumentControlsTheDefault` |
| M3 | `componentBoundaryRejectsLineBreaksBeforeTrimming` |
| M4、M5 | `bothReportersRecoverTheOriginalCasesAndLocations` |
| M6、M10 | `onlyAMatchingTrailerCommitsASuite` |
| M7〜M9 | `limitsDiscardOnlyTheOversizedSuite` |

```sh
heavy ./gradlew --max-workers=1 --no-parallel test --rerun --tests "*${class}.${method}"
```

毎回対象ファイルを元に戻す。該当メソッドの新しい JUnit XML で、意図した入力による
アサーション失敗を確認した場合だけ検出に数える。ビルド失敗やタイムアウトは判定不能として分ける。
最後に無変更で再実行する。対象は選んだ単独変異だけに限る。

| ID | 実装の変更 | 検出すべき違い |
|---|---|---|
| M1 | `Cabal.kt` の `args.takeWhile { it != "--" }` を `args` に変更 | 区切り後の指定で既定値が消える |
| M2 | 詳細指定の名前の一致条件を `it.startsWith("--test-show-details") \|\| it.startsWith("--show-details")` に変更 | 類似名が明示扱いになる |
| M3 | `target.none` を `target.trim().none` に変更 | 端に改行のある名前を受理する |
| M4 | `CabalResults.kt` の `locations[...]` の読み取りを `locations[failed]` に変更 | 番号を振り直すと失敗位置が入れ替わる |
| M5 | 新スイート開始時の `lines.clear()` を削除 | 中断したスイートの本文が次に残る |
| M6 | PASS 終了条件を `(line.startsWith("Test suite ") && line.endsWith(": PASS"))` に変更 | 別名の終了行で結果を確定する |
| M7 | `line.length > 8192` を `>=` に変更 | 行長 8192 を捨てる |
| M8 | `lines.size >= 50000` を `>` に変更 | 本文 50001 行を許す |
| M9 | `groups.size >= 64` を `>` に変更 | 65 階層を許す |
| M10 | FAIL 終了条件を `(line.startsWith("Test suite ") && line.endsWith(": FAIL"))` に変更 | 別名の失敗終了行で結果を確定する |

## 検証結果

JDK 21 の Linux で新規 6 件と既存 14 件が成功した。上記の単独変異は 10 件検出、0 件生存、0 件判定不能。
変異の適用前と全件の復元後も新規 6 件が成功した。例えば M1 は seed `33001` の index 6 で
`--enable-tests -- "--show-details=always"` から始まる入力の既定値が消えた。
M4 は seed `33002` の index 0 で `Spec0.hs:208:3` と `Spec1.hs:358:3` が入れ替わった。

終了行の照合を PASS だけで検査していた時点では、M10 を適用しても 20 件すべてが成功した。
FAIL も含めて、同名なら結果が残り別名なら消えることを検査すると、
`Test suite other: FAIL` で `middle` が残る反例を検出できた。
