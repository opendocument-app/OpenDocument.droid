# Repository guidance

See README.md for build, release, signing, and translation commands.

## Checks

- `./gradlew assembleDebug` builds Lite, Pro, and Foss.
- `./gradlew testProDebugUnitTest connectedAndroidTest` runs JVM and device tests.
- `./gradlew spotlessApply spotlessCheck lintProDebug lintLiteDebug` formats and checks code.

## Architecture

Source: `app/src/main/java/app/opendocument/droid/`.

- `document/`: loading, showing, and saving a document.
- `library/`: open and recent documents, checkpoints, and grants.
- `settings/`: what the reader set, and what the app counts.
- `files/`: helpers around files and streams.
- `ui/`: activities, fragments, dialogs, and widgets; `ui/document/` is around an open document,
  `ui/support/` what asks for support or comes up by itself.
- `nonfree/`: logging, billing, ads, and edition capabilities.

`DocumentHalves` has a `DocumentLoader` for each document on screen. Its worker thread runs
`FileCache` → `FileIdentifier` → `CoreLoader`; results return on the main thread.
`CoreLoader` renders a document and serves it on its `CoreServer`. `EditWriter` applies the edits of
a page to a fresh decode, for `DocumentSaver` and `Checkpoints`. `CoreFiles` opens the files for all
of them. Keep one kind of loader and one rendering backend. Unsupported formats belong in
OpenDocument.core; documents stay on the device.

`MainActivity` connects its parts and holds no logic of theirs: `OpenDocumentSwitcher` turns to
another open document, `DocumentHalves` has the one or two on screen, `LaunchPrompts` decides what
comes up by itself. In `DocumentFragment`, `DocumentSaving` saves, `EditsKeeper` keeps
unsaved edits, `DocumentEditing` drives the strip, and `DocumentMenu` says which actions a document
takes. `DocumentViewModel` is the one place for the state of the document on screen. It and an
`OpenDocument` change only through their own operations. Give a new concern
a class of its own rather than more members to `MainActivity`, `DocumentFragment` or `PageView`.

`DocumentRequest` describes the open request; `IdentifiedFile` describes the cached
copy; `LoadedDocument` adds rendered parts and core capabilities.

`LandingFragment` shows recents; its gear opens `SettingsFragment`. `DocumentFragment` displays documents
in `PageView`, with `DocumentActions` above the page. Document actions belong there;
app settings and consent belong on the landing screen. "Support the app" is on both.

## Build and editions

Minimum SDK 26, target 36, compile 37. Compile and target differ intentionally.
AGP supplies Kotlin support; do not apply the Kotlin Android plugin. Only the compiler plugin
`parcelize` is applied, for what goes into the saved state. The root build names one with
`apply false` only to raise the compiler's version. Versions live in
`gradle/libs.versions.toml`. Keep R8, resource shrinking, and configuration caching.
The release version comes from `-Podr.version`; do not duplicate it in the manifest.

| Edition | Ads and consent | Play review | Advanced editing |
|---|---|---|---|
| Lite | yes | yes | no |
| Pro | no | yes | yes |
| Foss | no | no | yes |

`src/ads` and `src/noAds`, and `src/review` and `src/noReview`, provide matching APIs.
Add methods to both implementations. Use `Features`, never `BuildConfig.FLAVOR`.
`Store.open` may run again after Play Services resolution.
Analytics and crash reporting only log locally.

Lite sells one auto-renewing yearly pass (`Entitlement.PASS_PRODUCT`) that removes ads
and unlocks Pro features. `SupportOffers.offerPass` shows it with a link to Pro, also from
the gate. Pro and Foss go to GitHub Sponsors; only Lite and Foss promote support.
`BillingManager` asks Play at each launch. Old lifetime purchases give Pro; never revoke
them. An ended pass takes effect at the next launch. `Features.advancedEditing` reads the
entitlement, so a gain renders the open document again for the editing scope.

The app compiles no native code. Use the single `odr-core-android` AAR for matching
Java bindings and JNI libraries. Keep bindings compatible with API 26.
The core AAR keeps debug info in its libraries. AGP strips them with the NDK that
`libs.versions.toml` pins; CI installs that NDK and `verify-stripped.sh` checks releases.

## Stable identities

- Namespace: `app.opendocument.droid`.
- Application IDs: `at.tomtasche.reader`, `.pro`, and `.foss`. Never rename them.
- Keep historical `at.tomtasche.reader.*` activity aliases for launcher pins and defaults.
- FileProvider authorities and default preference filenames follow the application ID.
- Foss installs beside Play editions; F-Droid strips its suffix for its existing listing.

## Formats and rendering

`SupportedDocumentTypes` derives renderable formats from the core's `translateHtml`
capability. Claimed formats are documents plus text, CSV, Markdown, archives, and images.
The manifest and `SupportedFormatsTest` must match these claims.

Use `Odr.mimetype` after caching and canonicalize aliases.

The core refuses bytes that are not text, but reads an empty file as text, so
`FileIdentifier` rejects those. `CoreLoader` passes the document's name to the core, which
tells Markdown from text by it.

Use core capabilities to determine editability and decryption. Carry the result as
`EditingKind`; do not duplicate editable-format lists in the UI. Unreadable formats
use the unsupported callback, reopen offer, and contact dialog.

## Editing

- Render with editor support once. Entering edit mode calls `odr.editing.enable()`.
- Scripts for the page of more than one call go into `res/raw/page.js`, called by `PageScript`.
- Use `HtmlConfig.hostMessageHandler` for page callbacks; do not inject replacements.
- Lite uses paragraph scope until it holds Pro. `outOfScope` offers the pass.
- Gate individual tools, not the entire edit mode. Highlighting and sheet fill remain free.
- Undo, redo, and save belong to the action bar; formatting belongs to `EditingTools`. From
  600dp undo and redo are at the end of the strip, and Save and Done are words.
- Ask the page what it takes (`PageView.offers`) before offering a tool. Its `documentGestures` are
  what Pro adds; keep no list of them.
- An editable workbook is one page with all sheets, so that the page can add, move, and
  delete them; a large one falls back to a page per sheet.
- The overview is `OverviewController`. Its pictures come from `PagePictures`: a second, non-editable
  core service and a WebView without network, one page at a time, in memory only. Pending pdf page
  changes are drawn by the app; pending marks are not in the pictures.
- `Autosave` decides when edits are kept, `Checkpoints` writes them on its own thread by applying
  the payload to a fresh decode. They never touch the user's file, and a payload of a file with a
  password never reaches the disk.
- `OpenDocuments` is the list of open documents, shared by every window and stored. Only the ones on
  screen are loaded; another one is its cached copy, or its checkpoint where it has edits.
  `FileCache` keeps the copies of the open ones.
- From 600dp the open documents are tabs (`DocumentTabs`), and from 800dp two fit side by side, each
  with its own fragment, loader and core server. The strip, the bar and the keys act on
  `MainActivity.documentFragment`, the one last touched.
- Let the page arm PDF tools through `odr.annotation.press` and `markOnSelection`.
- The signature is a stamp: `odr.annotation.setStamp`, then the `stamp` tool. `SignatureStore`
  keeps it by folder, `noBackupFilesDir` for this device and `filesDir` for backups; add no
  backup rules for it.
- Reopen the cached original for each save attempt; partially applied edits cannot be retried.

## Display and storage

Night mode uses AppCompat's local mode. Clear the override when it matches the system.
Document darkening defaults to the core's color-scheme capability, with overrides per kind.
Translate both schemes with `HtmlColorScheme.SYSTEM`; toggle darkening without re-rendering.

`PaginationSetting` sets `textDocumentMargin` and `textDocumentPagination`, for text documents
only. Re-render while retaining the selected tab and the place. Keep the existing
landing-screen margins setting.

`TextSizeSetting` is one reading size for every text document, in ten steps, following the
phone's font size until the reader picks one. Pass it as `HtmlConfig.textScale`; change the
open page with `odr.setTextScale`, without re-rendering. Offer it where the page answers
`odr.getTextScale`. The WebView's own text zoom stays at 100.

The core knows where the reader is: `PageView.place` is what `odr.getPosition()` last answered,
and `odr.setPosition` goes back there. Do not scroll the page from the app to restore a place.

WebView owns fit and zoom through `useWideViewPort` and `loadWithOverviewMode`.
Do not fix `HtmlConfig.viewportWidth` to the opening screen width.

Declare no storage permission. Open one file through SAF. Save writes edits back into it
when the grant and the provider allow writing (`WritableUri`), and asks where otherwise.
`PersistedUriPermissions` retains grants for recents and pending loads. Do not release
one immediately after `loadUri`, which only queues the read.

## What's new

The pages open by themselves only on a launch from the icon. A document opened from another
app gets a snackbar pointing at them instead, once per `WhatsNew.NUMBER`.

## Review invitations

Count fresh document opens, excluding reloads and app launches. Ask on the landing screen
or when a document is closed, never while opening it or after a failed load. Ask after every
3 additional documents, at least two weeks apart, with no limit on the number of asks.
Record an ask when handed to Play, even if Play's quota prevents display.
Foss has no store to rate in: it asks for a GitHub star or issue in its own dialog, at most
twice, and never again once either is taken. It does not ask as an externally opened document is left.

## Tests and screenshots

`tools/render-sweep` records corpus renders, text, and logs. `tools/screen-tour` walks the
UI and compares builds. These are inspection tools, not assertions. Extend screen-tour's
lookup lists before using raw coordinate taps.

Device tests of an open document extend `DocumentTests`, one class per feature.

`ScreenshotTests` runs only with a named device and requires API 35+. It writes to
`additionalTestOutputDir`, which survives test APK cleanup. Generate fixtures with
`scripts/make-screenshot-documents.py`, which wraps the `sampledoc` package pinned in
`scripts/requirements.txt`; change document wording there, not here. Keep the locale mapping
in `store_screenshots.py`.

Capture phone and tablet sets, with the tablet filling both Play tablet slots. Capture
both `04-edit` and `04-edit-lite`; staging selects the edition's image. Screenshot failure
must not block listing text uploads. Do not add screenshot hooks to production code.

Use JVM annotations only where reflection requires them: instrumented JUnit `@BeforeClass`/`@AfterClass` methods.
