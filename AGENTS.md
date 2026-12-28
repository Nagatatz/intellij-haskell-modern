# AGENTS.md

## Project boundaries

This is a Kotlin/JVM 21 plugin for IntelliJ IDEA with Haskell and Cabal file support and HLS integration through IntelliJ's built-in LSP client. Keep IDE compatibility aligned with `build.gradle.kts` and `gradle.properties`. Follow [docs/DESIGN.md](docs/DESIGN.md) for architecture. Use the Gradle wrapper, not a separately installed Gradle.

## Workflow and verification

- Track scope, acceptance criteria, decisions and handoff in GitHub Issues. Do not use a parallel local task ledger.
- Run `./gradlew test buildPlugin verifyPlugin` (on Windows: `gradlew.bat test buildPlugin verifyPlugin`). For IDE integration changes, also record which IDE, host route (local, WSL or Dev Container) and HLS version were exercised. A successful plugin build does not prove those integrations work.
- Report commands and results. Distinguish checks not run from passing checks. Publication to JetBrains Marketplace is separate from validation.

## Required verification for code changes

Use all three for affected application logic: mutation testing, formal verification, and property-based testing. Store measurable acceptance criteria and results in the Issue/PR. Start with HLS selection, launch configuration, and URI/host boundaries. Evaluate mutations (investigate surviving non-equivalent cases). Give property failures a seed or counterexample. State the model/proof's assumptions and check how it maps to implementation tests. If any technique is missing or unrun, record the gap and keep the verification incomplete. Do not represent a bounded model check as an unbounded proof.



<!-- claude-project-template:github-workflow sha256=2dde8dd3305cf96fa43f4268842f8db1-9c534a68b6a49ebd66b6e92961c6633b -->

## GitHub での開発手順

1. **優先順位を確かめる。** GitHub Milestone の目標と優先順、各 Issue の依存関係を読み、着手する Issue を決める。該当するものが無ければ作成してマイルストーンに紐付ける。優先順位が不明なら依頼者に確認する。
2. **Issue を作業の唯一の正本にする。** 背景・対象範囲・対象外を書き、本文の `## DoD` に完了条件を一つずつ `- [ ] 条件。確かめ方: コマンドと期待結果` の形で書いて合意する。進捗は確認できた項目だけ `[x]` にする。方針を決めたら、選んだ案、見送った案、理由を Issue の本文かコメントに残す。会話や `.steering/`、`tasklist.md` に別の正本を作らない。
3. **Issue ごとにブランチを分ける。** 最新の取り込み先から `feature/123-export` や `fix/124-empty-input` のように Issue 番号を含むブランチを切る。並行作業は worktree も分ける。既定ブランチに直接コミットせず、別件の変更を混ぜない。
4. **実装して検証する。** 実装と指摘の修正は Codex GPT-6.3-Astra（effort `max`）が担当する。テストと文書も更新し、DoD の確認手順とプロジェクトのテスト・lint・ビルドを実行する。変更した操作は実際に試す。結果を確認して対象の変更だけをコミットする。
5. **PR 作成前に独立レビューを受ける。** draft も対象。新規・既存の導入先とも、`auto-pr-description.yml` など PR 本文を自動で上書きする処理が有効・不明なら、管理者が無効化を確認するまで作成を保留する。最新の base を取得し、base と HEAD の SHA を固定する。実装の会話を引き継がない別の Codex GPT-6.2-Sol を `codex exec -m gpt-6.2-sol -s read-only --effort high -` で起動し、`git diff <base SHA>...<head SHA>` の全差分、最新の Issue 本文の DoD、検証結果を標準入力で渡す。標準エラーの実行ヘッダでモデル・effort・読み取り専用設定を確かめ、終了値と回答の判定も確認する。各条件の充足、回帰、テスト漏れを点検させ、編集や投稿はさせない。指摘を直したら再検証し、新しい SHA で Sol の再レビューを受ける。作成直前に base・head・DoD を照合し、変わっていればやり直す。指定モデルが使えない、判定できない、要修正が残る場合は代用せず、PR 作成を止めて報告する。
6. **PR に変更と検証の証拠を書く。** `Closes #123` で Issue と結ぶ。分割した途中の PR は `Refs #123` と対象の DoD 項目を書く。変更点、影響、条件ごとの検証コマンドと結果、失敗・未実施と理由、Sol が確認した base・head の SHA、判定、指摘への対応と再確認結果を記載する。判断理由は Issue へリンクする。作成直後に実際の両ブランチ名・両 SHA と最新の DoD を照合し、作成時の処理が終わった後にも Issue へのリンクと必須の記録が本文に残ることを確認する。不一致・欠落があれば draft を保ち、再検証・再レビュー後に本文を更新する。追加修正も同じ手順で確認し、記録を更新する。マージは承認と必要な検査が揃ってから行う。
