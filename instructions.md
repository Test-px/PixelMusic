# PixelMusic Project Instructions

This document guides contributors and AI agents working on **PixelMusic** (`ABHIJAT-DEV/PM`).

---

## 1. Editions & Repository Architecture

PixelMusic is a unified Android Gradle project with **two `edition` product flavors** in `app/build.gradle.kts`:

| Edition | `applicationId` | `BuildConfig.IS_OFFLINE_EDITION` | Purpose |
| :--- | :--- | :--- | :--- |
| **`ytm`** (Online) | `com.saurav.pixelmusic` | `false` | Full YouTube Music streaming + local audio player |
| **`offline`** (Local) | `com.saurav.pm.local` | `true` | Local-only offline audio player (no YouTube/streaming/cloud features) |
| **Test / Beta** | `com.saurav.pixelmusic.test` | `false` | Beta channel of the **`ytm` (online)** app built by `.github/workflows/Test.yaml` |

### Source-Set Layout
* **`app/src/main/`** — Shared UI, playback engine, Room database, local library, lyrics & translation, equalizer, theming, and AI playlist/lyrics infrastructure.
* **`app/src/ytm/`** — Online-only code and dependencies (`innertube`, `data/remote/youtube`, `cipher`, YT browse/auth, PO-token, `PixelJam`, `Shazam` recognition, `Last.fm`, `JioSaavn`, `Spotify` import, `QuickPicksViewModel`, `FavoriteArtistReleasesViewModel`, `SmartMixViewModel`).
* **`app/src/offline/`** — Lightweight offline implementations (`OfflineEditionHooks`, `OfflineEditionUiBridge`, `EditionModule`) providing no-op stubs for online hooks and local-only equivalents (such as local Daily Mix generation).

### How Shared Code Connects to Editions
Shared code in `app/src/main/` **must never** import `ytm`-only classes or `ytmImplementation` dependencies directly. Instead, it communicates through:
1. **`EditionHooks`** (`app/src/main/.../edition/EditionHooks.kt`) — Non-UI service, playback, sync, search, and data hooks (`YtmEditionHooks` vs `OfflineEditionHooks`).
2. **`EditionUiBridge`** (`app/src/main/.../edition/EditionUiBridge.kt`) — Composable hosts and navigation route registration (`YtmEditionUiBridge` vs `OfflineEditionUiBridge`).
3. **`BuildConfig.IS_OFFLINE_EDITION`** — Compile-time flag used in `main/` to hide online-only buttons, tabs, settings, and actions in the `offline` flavor without breaking `ytm`.

### YTM-Only Dependencies (`ytmImplementation`)
`innertubex`, `kotlin-onetimepassword`, `androidx.webkit`, `media3-exoplayer-hls`, `NewPipeExtractor`, and `nanojson` are only available in `ytm`.

---

## 2. How to Process a Request or Prompt

Before writing any code, classify the request and decide which edition(s) it belongs to:

1. **Determine Target Edition**:
   * **Both (`ytm` + `offline`)**: Core playback, audio effects/EQ, local file scanning, tag editing, lyrics rendering & AI/Google translation, themes, backup/restore, general UI/UX fixes. Implement in `app/src/main/`.
   * **Online-only (`ytm` + Test)**: YouTube Music search/browse/playback, Explore/Charts/Podcasts/Moods, Quick Picks, PixelJam, Shazam recognition, Last.fm, JioSaavn fallback, YouTube/Spotify link import, cloud sync, cloud storage filters. Implement in `app/src/ytm/` (and wire via `EditionHooks` / `EditionUiBridge` if called from `main/`).
   * **Offline-only (`offline`)**: Local-library-only behaviors, hiding online/cloud UI elements that leaked into the offline app (`!BuildConfig.IS_OFFLINE_EDITION` guards in `main/`), or offline-specific `OfflineEditionUiBridge` / `OfflineEditionHooks` behavior.
   * **Ambiguous requests**: If a new feature request could reasonably apply to `ytm`, `offline`, or both and it isn't clear from context, **ask the user** before committing.

2. **Check Both Flavors When Editing `app/src/main/`**:
   * Any edit to `app/src/main/` compiles into **both** `ytm` and `offline`.
   * Never leave online-only buttons (e.g., Cloud filters, Online/Offline source tabs, YouTube/Spotify link imports, Smart Mix, PixelJam, Explore) unguarded in `offline`.
   * Conversely, never accidentally gate an online feature in `ytm` when adding `IS_OFFLINE_EDITION` checks.

3. **Check `YtmEditionHooks` / `YtmEditionUiBridge` for Parity**:
   * When migrating or refactoring features out of `main/`, verify that `YtmEditionHooks` and `YtmEditionUiBridge` implement the full behavior (not empty stubs) and that `OfflineEditionHooks` / `OfflineEditionUiBridge` provide safe local fallbacks.

---

## 3. CI/CD Workflows & Build Rules

| Workflow | File | Purpose | When to Trigger |
| :--- | :--- | :--- | :--- |
| **🔨 Manual Test Build** | `.github/workflows/Test.yaml` | Builds **only `:app:assembleYtmRelease`** (`com.saurav.pixelmusic.test`), syncs stripped source, and publishes test APKs to `Test-px/PixelMusic`. | After Android code edits when verifying/shipping a test build. |
| **🚀 Release Build (YTM & Offline Matrix)** | `.github/workflows/release.yml` | Builds both `ytm` and `offline` release APKs, publishes APKs to both `ABHIJAT-DEV/PM` and `Saurav-02/PixelMusic`, and syncs stripped history-free source to `Saurav-02/PixelMusic` (`master`). | **Only** when explicitly requested by the owner. |
| **📦 Offline Release Build (Local Only)** | `.github/workflows/release-offline.yml` | Dedicated offline-only release build publishing to `ABHIJAT-DEV/PM`. | **Only** when explicitly requested by the owner. |

### Hard Rules
* **Test version = Online (`ytm`) only**: `Test.yaml` must always replicate the upcoming **online (`ytm`)** version, never `offline`. Do not build or publish `offline` APKs in `Test.yaml`.
* **Commit directly to `main`**: Always commit changes directly to `main` on `ABHIJAT-DEV/PM` with a clear, concise commit message (do not open pull requests).
* **Asynchronous CI loop**: After triggering a workflow, do not block/poll for 10+ minutes in the same turn. Return the commit hash and workflow run URL immediately, then check `get_build_status` (and `get_build_log` if failed) on the next turn.
* **In-app updating**: All editions check `https://pixelmusic-updater.atappu805.workers.dev/updater/check` (`ytm` uses default/stable, `offline` uses `?channel=offline`, `test` uses `?channel=test`). Never query GitHub Releases directly from app code.
* **UI & Dependencies**: Use solid Material 3 Expressive tonal surfaces (no wireframes, transparent bordered boxes, or glass blur effects). Pin JitPack dependencies to release tags, never raw commit SHAs.
* **Related repositories**:
  * `atappu805/page` (`main`): Website (`https://pixelmusic.pages.dev`). Only modify for website tasks.
  * `Test-px/PixelMusic`: Auto-synced by `Test.yaml`. Never modify directly.
  * `Saurav-02/PixelMusic` (`master`): Public source & release mirror auto-synced by `release.yml` (stripped of `.github`, keystores, `instructions.md`, and git history). Never modify directly.
  * `atappu805/Mcp-2`: GitHub MCP bridge. Never modify unless explicitly instructed by the owner.
