<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# Haskell Modern Changelog

## [Unreleased]

### Added

- Inline types from HLS for simple local `let` bindings when inlay hints are enabled.

### Fixed

- Refresh evaluation links on HLS eval setting changes in open editors.
- Enable HLS rename and optional semantic highlighting for files parsed by the Haskell plugin.

## [0.2.0] - 2026-12-28

### Added

- Cabal test results for hspec and tasty with a tree, source positions and a separate console
- Project GHC and HLS compatibility checks in Check Haskell Toolchain
- Offline Hackage index search and completion, dependency insertion with Undo, and source downloads with cabal get
- An IntelliJ IDEA smoke test that installs the distribution, opens Haskell settings and edits a Haskell file

## [0.1.0] - 2026-12-28

### Added

- Haskell (`.hs`, `.hs-boot`, `.hsig`, `.hsc`) and Cabal file types with lexer-based highlighting, commenter and brace matching
- Haskell Language Server integration via the IntelliJ Platform LSP API (auto-detect from PATH / ghcup, WSL / Dev Container aware)
- Settings: HLS path, extra arguments, formatter, cabal formatter, hlint, semantic tokens, extra HLS JSON
- Hoogle tool window and *Search Hoogle* action (Alt+Shift+H), HTTP API or `hoogle` CLI
- Quick Documentation from HLS hover with Hoogle / Hackage fallback
- Cabal build, run, test, bench and REPL configurations, compiler links and editor actions for GHCi
- Cabal fields, LANGUAGE and OPTIONS_GHC completion, Haskell live templates and on-demand toolchain diagnostics
- Inlay hint, code lens and eval settings and an explicit local Hoogle index update
- GitHub Actions checks, including a verified ZIP and SHA-256 checksum for manual installation
