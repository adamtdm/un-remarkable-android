# Un-remarkable for Android

A standalone Android app for reMarkable owners: read your notebooks and PDFs on your phone, capture notes and meetings straight into your library, and shrink heavy comics for the tablet. No server needed.

It talks to the reMarkable cloud directly (the `sync15` protocol the official apps use), so there is no Docker container, desktop app or jailbreak involved. It works with the Paper Pro, reMarkable 2 and reMarkable 1.

> **Unofficial.** Not affiliated with or endorsed by reMarkable AS. It uses the same undocumented cloud API as the official apps, and that API can change without notice.

## Screenshots

Screenshots will live in [`docs/screenshots/`](docs/screenshots/).

| Library (phone) | Reader | Unfolded (side menu + reader) | Meeting notes |
|---|---|---|---|
| _TODO: `docs/screenshots/library-phone.png`_ | _TODO: `docs/screenshots/reader.png`_ | _TODO: `docs/screenshots/unfolded.png`_ | _TODO: `docs/screenshots/meeting.png`_ |

## Walkthrough

- _TODO: 60–90 second walkthrough video, including folded → unfolded on a foldable (link to follow)_

## Why it exists

The tablet is where you write, but your phone is what's in your pocket. The official mobile app is built for viewing and importing files. I wanted the phone to be a proper companion:

- reading a notebook or comic with your ink on it, in dark mode, at night;
- getting a thought, a task or a meeting onto the tablet without opening a laptop;
- sending a heavy comic to the tablet already sized for its screen, so pages turn quickly.

And all of it without running a server at home.

## Features

### Reading
- **Notebooks drawn as vectors** from the tablet's `.rm` files (v3, v5 and v6), with pen colours, highlighter and typed text. PDFs are rendered with Android's `PdfRenderer`, with your tablet ink on top.
- **Dark mode**: notebook ink is redrawn with a dark palette that keeps pen colours. PDF pages are inverted, except comics and artwork, which are detected and left alone. There's a per-document override.
- **Themes**: Basalt Dark, Warm Paper, or follow the system.
- **Two-page spreads** (2-up), fit page or width, pinch-to-zoom, and fullscreen.
- **Page turns** by swipe, edge tap, or both (your choice in Settings).
- **Navigate**: page thumbnails (filter to bookmarked or annotated pages), PDF table of contents, jump to page and bookmarks.
- **Reading position syncs both ways**: the tablet opens on the page you left on your phone.
- EPUBs open as a plain-text fallback. They aren't laid out like the tablet does.

### Finding
- **Library** with folders and breadcrumbs, recent documents, pinned favourites, grid or list view, and sorting by modified date, name or page count.
- **Filters**: notebooks, PDF and EPUB, optimised files, pinned.
- **Search** by title and tag. It's a simple match on titles and tags, not a full-text search.

### Capturing and meetings
- **Quick capture**: type a note or a task. It becomes a one-page PDF in the current folder and uploads at the next sync.
- **Meeting notes**: record a meeting with live transcription (Android's speech recogniser) and type your own notes alongside. The result is a PDF in a "Meeting Notes" folder, with your notes on page 1 and the transcript on page 2, ready to annotate on the tablet.
- **Annotate on the phone** with a simple pen, then export an annotated PDF. Phone annotations stay on the phone; they aren't written back to the tablet's notebook.

### Sending things to the tablet
- **Converter**: optimises PDFs, CBZ/ZIP comics and images for the tablet's screen. Five quality stops, two-page spread splitting and right-to-left (manga) order, with profiles for Paper Pro (portrait or landscape), reMarkable 2 and reMarkable 1.
- **Share sheet**: share a PDF, EPUB or comic from any app to Un-remarkable to add or convert it.
- **Sleep Screen Studio**: makes a `suspended.png` with your name and contact details for your tablet model. The app makes the image only; putting it on the tablet needs developer mode or SSH access.

### Sync
- **Pair once** with a one-time code from my.remarkable.com.
- **Incremental sync**: checks the root first, then downloads only the document indexes that changed. Page files download when you open them, into a content-addressed cache.
- **Writes back**: new folders, uploads (captures, meetings, converted files), reading positions, and delete (moves the document to the reMarkable trash).
- **Careful with your data**: local items stay local until the cloud confirms them, requests back off on HTTP 429 and 5xx errors, and the local root only moves forward when the app was already in sync.

### Large screens and foldables
- At **600dp and wider** (an unfolded foldable, a tablet or landscape), the app switches to a two-pane layout: a side menu (library, search, pinned, capture, meetings, converter, sync, settings) next to a main stage. Documents open in the stage, the side menu folds down to a 72dp rail, and it hides entirely in fullscreen reading.
- **Below 600dp** (a phone or a folded cover screen), it's a single stage: the reader slides in over the library.
- Folding and unfolding keeps your place, because the activity handles size changes itself instead of restarting.
- **Keyboard shortcuts** with a hardware keyboard: Ctrl+F search, Ctrl+N quick capture, Ctrl+R sync, Esc back.

The layout is width-based. It doesn't yet use Jetpack WindowManager's fold or hinge information, so there's no tabletop (half-open) posture, and two-page spreads are a manual toggle rather than switching on automatically when you unfold.

## AI and MCP

None in this app. It sends nothing to any AI service. The [container](https://github.com/adamtdm/Un-remarkable) and [Mac app](https://github.com/adamtdm/un-remarkable-for-mac) have the MCP server, task extraction and AI meeting notes.

## Compared with the official reMarkable mobile app

The official app is supported and maintained, and it's the way to manage your account, Connect subscription and integrations. This app focuses on other jobs:

| | Official mobile app | Un-remarkable for Android |
|---|---|---|
| Read notebooks and PDFs | Yes | Yes, plus dark mode, 2-up spreads and swipe or tap turns |
| Record a meeting into a notebook for the tablet | Not offered | Live transcript plus your notes, saved as a PDF |
| Resize comics and scans for the tablet's screen | Not offered | 5-stop converter with spread splitting |
| Reading position shared with the tablet | Not offered | Both ways |
| Two-pane layout on foldables and tablets | Not offered | Side menu plus stage at 600dp and wider |
| Support, guaranteed compatibility, Connect features | Yes | No. Unofficial and can break when the API changes |

## Install and quick start

There's no published release yet, so build the APK yourself (below) and install it with `adb install app/build/outputs/apk/debug/app-debug.apk`. It needs Android 8.0 (API 26) or newer.

1. Open the app.
2. Get a one-time code from [my.remarkable.com/device/desktop/connect](https://my.remarkable.com/device/desktop/connect).
3. Enter the 8-character code and tap **Pair with reMarkable**. Your library syncs straight away, and again each time you open the app or pull to refresh.

## Build and test

You need JDK 21 and the Android SDK (platform 34). Point `ANDROID_HOME` at the SDK, or set `sdk.dir` in `local.properties`.

```bash
./gradlew test            # unit tests for all modules
./gradlew assembleDebug   # APK in app/build/outputs/apk/debug/
```

## Architecture

```
app/              Android app: Compose UI, PDF and notebook rendering, local storage, meeting recorder
core/model/       Shared data types (documents, metadata, index entries, device profiles)
core/cloud/       Pairing, sync15 client, sync engine, content-addressed blob store
core/render/      .rm stroke file parser, colour palettes, SVG renderer
core/converter/   Spread splitting, quality profiles, image-to-PDF writer
```

The `core` modules are plain Kotlin/JVM with no Android dependency, so their tests (using OkHttp's `MockWebServer`) run quickly on any machine. Stack: Kotlin 2.0, Jetpack Compose with Material 3, OkHttp, kotlinx.serialization, min SDK 26, target SDK 34.

There's no database: the library is a JSON file, page files are content-addressed blobs, and settings live in SharedPreferences. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for how pairing, sync and cloud writes work.

## How the three apps fit together

Un-remarkable is three independent apps. Each one talks to the reMarkable cloud directly over `sync15`; they don't share a database or talk to each other. The cloud is the shared source of truth, so anything one app writes (a notebook, a delivery, a moved file) reaches the tablet and the other apps through the normal sync.

| | [Container](https://github.com/adamtdm/Un-remarkable) | [Android](https://github.com/adamtdm/un-remarkable-android) (this repo) | [Mac](https://github.com/adamtdm/un-remarkable-for-mac) |
|---|---|---|---|
| Runs on | A home server or always-on machine | Your phone | Your Mac |
| Best for | Always-on jobs, browser access, MCP on your network | Reading, capture and meetings on the go | Reading, meetings, Ask and search at a desk |
| Background jobs | Tasks notebook, deliveries | None | Optional ("Operate as a server") |

**Only one app should maintain the tablet's Tasks notebook.** Both the container and the Mac app can rebuild it, and if both do they overwrite each other. Pick one: in the container, untick **Keep Tasks notebook on tablet** (or set `RMC_TASKS_NOTEBOOK_SYNC=false`); in the Mac app, switch off the Tasks notebook under Settings › Server. The Android app never writes the Tasks notebook. Its quick-capture tasks are separate PDFs tagged "Task".

## Privacy

- Your reMarkable device token is kept in the app's private storage and excluded from Android backups.
- The app talks only to reMarkable's servers. There's no analytics.
- Meeting transcription uses Android's speech recogniser, which may use Google's servers, depending on your device.

## Licence

[MIT](LICENSE).
