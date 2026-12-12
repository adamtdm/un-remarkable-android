# Un-remarkable for Android

An Android app for **reMarkable Paper Pro**, **reMarkable Paper Pro Move**, **reMarkable 2**, and **reMarkable 1** that syncs directly with reMarkable Cloud (`sync15`) and optionally connects to an Un-remarkable companion server (Docker container or Mac app).

---

## Features

- **Direct reMarkable Cloud Sync (`sync15`):**
  - Pairs directly with `my.remarkable.com` using an 8-character one-time device code.
  - Encrypts reMarkable cloud tokens and optional companion API tokens with Android Keystore (`AES/GCM/NoPadding`).
  - Stores library metadata as JSON files and caches content-addressed document blobs locally (`filesDir/blobs/`).
  - Supports remote folder creation, rename, pin/favorite, move, delete/restore, and reading-position sync.
- **Background Sync (`WorkManager`):**
  - Optional periodic background sync every 30 minutes (network-connected and battery-not-low constraints) that syncs the cloud library and refreshes the companion cache.
  - Toggleable in **Settings → Sync & Storage Cache** alongside *Auto-sync on startup*.
- **Optional Companion Server Mode (Companion API v1):**
  - Configure a companion URL and optional bearer token in **Settings → Companion Server**, with a **Test connection** check displaying app, version, task engine state, and advertised capabilities.
  - Features whose capabilities are absent on the companion are hidden automatically.
  - **Full-Text Search:** When connected with the `search` capability, library search queries the companion and displays highlighted snippets (`<mark>`) that open the reader at the matching page. Otherwise falls back to local title and tag filtering.
  - **Tasks:** When connected to a companion with `engine: true`, tasks list and mutate directly against the companion API (tick, add with stable ID, edit, delete, mark all complete). When unreachable, displays the last cached task list read-only with *"Companion unreachable since HH:MM"*. When no companion is configured, runs locally using synced notebooks and `tasks.json`.
  - **Highlights:** Dedicated screen listing library-wide highlights from `/api/highlights` grouped by book with page links and offline caching.
  - **Ask Library:** Question-and-answer screen backed by `/api/ask` (when the `ask` capability is present) with tappable page-level citations.
  - Retries the companion on app launch, pull-to-refresh, and every 5 minutes while open.
- **Native `.rm` & Document Reader:**
  - Parses `.rm` v6 binary stroke files and typed text paragraphs on-device (`RmBinaryParser`, `RmPageCanvasRenderer`) with dedicated light and dark pen palettes (`RmPalette`).
  - Renders PDFs and EPUBs with paged and continuous-scroll modes, dual-page spreads, right-to-left reading, pinch-to-zoom, swipe or edge-tap page turns, PDF table of contents, local bookmarks/annotations, and annotated PDF export.
- **On-Device Converter, Web Clipper & Capture:**
  - Optimizes PDF, CBZ, and image files on-device with 5-stop quality presets, automatic double-page spread splitting, manga right-to-left split order, and native Paper Pro / Paper Pro Move / RM2 / RM1 targets.
  - Android Share Sheet integration for PDF/EPUB/CBZ/ZIP files, web links, and plain text.
  - Built-in Web Clipper converting web pages into PDFs for your tablet.
  - Meeting Recorder with live Android speech-to-text (and audio recorder fallback) generating structured notebooks.
  - In-app Quick Capture dialog for tasks and quick notes.
- **Adaptive UI & Themes:**
  - Responsive phone (4-tab navigation) and foldable/tablet (collapsible side rail) layouts, plus an optional Experimental *Column Rules* workspace.
  - System, Basalt Dark, and Warm Paper themes with customizable accent colors.

---

## Project Structure

```
un-remarkable-android/
├── app/                  # Jetpack Compose UI, storage, companion client UI & WorkManager sync
├── core/
│   ├── cloud/            # reMarkable sync15 client, auth manager, blob store & CompanionClient
│   ├── converter/        # PDF image writer & 5-stop quality profiles
│   ├── model/            # Shared domain entities (DocumentItem, DocumentMetadata, DeviceProfile)
│   └── render/           # .rm v6 binary parser, scene model & light/dark pen palettes
└── docs/                 # Companion API contract, task specification & architecture notes
```

See [docs/COMPANION_API.md](docs/COMPANION_API.md) and [docs/TASKS.md](docs/TASKS.md) for the companion protocol and task behaviour contracts.

---

## Building & Testing

Create a local `local.properties` pointing to your Android SDK (`sdk.dir=/path/to/Android/Sdk`), then run:

```bash
./gradlew testDebugUnitTest assembleDebug
```
