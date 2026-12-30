# HLS の起動先とファイルの往復を確かめる

[#16](https://github.com/Nagatatz/intellij-haskell-modern/issues/16) のうち、HLS の作業ディレクトリ、診断、別モジュールへの定義移動を同じ条件で比較する。プロジェクト名は `経路 # %20`。末尾の3文字は空白に変換せず、そのままファイル名として扱う。二つのモジュールと `hie.yaml`（direct cradle、`-i.`）だけで再現でき、Cabal の依存解決や Hoogle は使わない。

## Linux ローカルの自動試験

JDK 21、Python 3、Xvfb、GHC 9.10.3、HLS 2.14.0.0 の wrapper を PATH に用意し、リポジトリのルートで実行する。

```bash
python3 -B scripts/check_hls_route.py test
```

一時ディレクトリの中継スクリプトを子プロセスの PATH の先頭に置き、Starter が新しい IDEA にビルドした ZIP を導入する。Driver は下記の操作を自動で行う。IDE の停止後に通信と保存内容を検査し、一時ディレクトリを削除する。GitHub Actions の **Verify plugin** でも手動実行時に **Run the real HLS path test in an isolated Linux IDE** を選べる。`hls-route-<SHA>` の `TEST-HlsRouteUiTest.xml` に IDE のビルドと操作結果が残る。通常の PR ではこの実 HLS 試験をスキップする。

## WSL と Dev Container での実機確認

テスト専用の環境と空の IDE プロファイルを使う。普段の IDE で Haskell 設定を変えると、開いているほかのプロジェクトにも影響する。

| 経路 | 準備する場所 | IDE から開く場所 |
| --- | --- | --- |
| WSL | テスト用ディストリビューションの Linux ファイルシステム上 | 隔離した Windows 版 IDEA から同じディストリビューションのプロジェクトを WSL 経由で開く |
| Dev Container | テスト用コンテナの中で IDE バックエンドと同じユーザーが利用する場所 | そのコンテナに接続した IDE バックエンドでプロジェクトを開く |

1. 対象の IDE またはバックエンドに検査対象の ZIP を導入する。ターゲット側の PATH に Python 3、GHC と対応する HLS wrapper が必要。ターゲットのシェルで次を実行する。`TMPDIR` には実行可能で IDE からも参照できるディレクトリを指定できる。

   ```bash
   ghc --version
   haskell-language-server-wrapper --version
   python3 -B scripts/check_hls_route.py prepare
   ```

2. 表示された **Project** を開く。Haskell ファイルを開く前に Settings → Languages & Frameworks → Haskell の **HLS executable** に表示されたターゲット内の絶対パスを設定する。中継スクリプトはこのプロジェクトのルートでのみ HLS を起動し、同じ記録先での再起動は拒否する。やり直すときは再度 `prepare` を実行する。
3. `Main.hs` の `routeMissing` に未定義の診断が出ることを確認する。名前を `routeAnswer` に置き換えて保存し、診断の消失を待つ。`routeAnswer` で **Go to Declaration** を実行して `Lib.hs` の3行目に移動することを確認する。
4. ターゲットのシェルで `python3 -B scripts/check_hls_route.py check "<Check directory の値>"` を実行する。成功時は次の順で9項目が並び、保存後の2ファイルも期待値と一致する。

   ```text
   HLS protocol and saved files OK: cwd root ready open diagnostic change clear definition lib
   ```

   失敗時は最初の未確認項目を調べる。`cwd` がなければターゲットでの起動と作業ディレクトリ、`root` は初期化時のプロジェクト、`open` は Main.hs の URI と初期本文、`lib` は定義応答の URI を確認する。中継が保存するのは固定の項目名だけで、通信本文や環境変数は保存しない。
5. 試験用 IDE を閉じ、今回作成した **Check directory** を片付ける。

## 照合の範囲

中継は URI をスラッシュで分けてから各要素を1回だけ復号する。初期化と定義要求の応答は、受理した要求の ID と照合する。定義要求の位置は修正した `routeAnswer` 上に限る。

試験用のソースは ASCII、改行は LF。診断の表示後に名前だけを修正する。全量更新と範囲指定の差分を順に適用して本文が期待値に一致したときに `change` を記録する。最初に開いた `Main.hs` は定義移動が済むまで閉じない。途中で閉じた場合、開き直した場合、修正後にさらに編集した場合は新しいプロジェクトでやり直す。診断に版番号があればその時点の本文の版と照合する。版番号がない場合は通信順と IDE 上の表示で判断するため、遅れて届いた別の版の診断を完全には区別できない。

## 結果の記録

コミット SHA、IDE のビルド、フロントエンドとバックエンドの OS、接続方法、GHC・HLS の版、9項目、IDE での診断の表示と消失、定義移動先と行を経路ごとに記録する。ローカルのパスやログ全文は共有しない。

`check` 単独では IDE の表示も接続方法も判定できない。WSL 内で Linux 版 IDEA を直接起動した場合は Linux ローカルとして記録する。コンテナ内で直接実行した場合も Dev Container への接続とは区別する。補完、名称変更、hover、着色切替、Hoogle CLI、Cabal は別に検査する。
