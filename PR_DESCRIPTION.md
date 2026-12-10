# feat: open models from Hugging Face with `llamatik://open_from_hf` links

## Summary

"Use this model → Local Apps" on a Hugging Face model page can now open Llamatik with
`llamatik://open_from_hf?model=<owner/repo>[&file=<path>]`. Llamatik shows what the link points to
(repository, description, file, quantization, size, whether it fits this device), and **nothing is
downloaded until the user confirms**. The download goes through the existing download orchestrator.

Format, flow, platform status, test commands and the Hugging Face registration snippet are in
`docs/HUGGING_FACE_DEEP_LINKS.md`. Nothing in Hugging Face's repository is changed.

## What changed

**Shared code (`shared/.../feature/deeplink`)**
- `HuggingFaceLink`: strict parser. Fixed scheme and route; only `model` and `file`, each once;
  `owner/name` repository id; relative `.gguf` path with no `..`, no leading or doubled `/`, no `\`, no `:`;
  length and control-character limits. Malformed input is refused, never thrown.
- `IncomingLinks` / `IncomingLinkRouter`: one entry point for every platform. Links wait until the UI
  listens (cold start loses nothing); an identical link within 3 s counts once.
- `HuggingFaceRepositoryReader`: public API only, no account or token; recognises not found, gated,
  private and unreachable.
- `HuggingFaceImportPlanner`: which GGUF files count (projectors and imatrix files do not), split models
  grouped and complete, requested file missing/unsupported, device-fit suggestion via `ModelChooser`,
  model kind (embedding models import as embeddings; image/video/speech recognised and refused for now,
  in one place).
- `HuggingFaceImportViewModel` / `HuggingFaceImportScreen`: loading, problem, review (with quantization
  chooser), downloading, done and failed states. Download / Cancel / Open existing model. A model already
  installed cannot be downloaded again; one already listed is reused. Leaving the screen cancels a running
  download. The download URL is built from the validated repository id and a path from the repository's own
  file list; the link never supplies a URL or destination.
- `ModelLibrary`: small interface over the existing model store so the workflow is testable.
- `ExternalLinkHandler` inside the root navigator; `MainApp` hooks it in.
- `PersistedCustomUrlModel` now keeps `size_mb` and split-model extra files, so imported models list
  correctly after a restart and delete every shard.
- `ModelChooser.requiredMb` / `fits` exposed for the review screen.
- 26 new `hfImport*` strings in all 12 languages.

**Platforms**
- Android: intent filter on `MainActivity` (`singleTask`), handled in `onCreate` (not on recreation) and
  `onNewIntent`; link cleared after use; replays from recents ignored.
- iOS: `CFBundleURLTypes` + SwiftUI `onOpenURL` → `IncomingLinks`.
- macOS: URL type in the packaged `Info.plist` + `Desktop.setOpenURIHandler`.
- Windows / Linux: link arrives as an argument; `DesktopLinkRelay` hands it to the running instance
  (exclusive lock + atomic file in `~/.llamatik/links/`) so no second copy of the app starts. Starting without a
  link is unchanged.
- Arch `PKGBUILD` registers the scheme. jpackage cannot register it for `.deb`/`.msi`, so
  `packaging/linux/register-url-handler.sh` and `packaging/windows/register-llamatik-protocol.ps1` are provided.
- Web: not supported (a browser page cannot register a scheme).

## Tests

59 new tests, all passing: `HuggingFaceLinkTest` (15), `IncomingLinkRouterTest` (5),
`HuggingFaceRepositoryReaderTest` (6), `HuggingFaceImportPlannerTest` (13),
`HuggingFaceImportViewModelTest` (14), `DesktopLinkRelayTest` (6, jvm). `:shared:jvmTest` and
`:sdk-agent:jvmTest` pass.

## Verification status

| Platform | Implemented | Verified |
|---|---|---|
| Android | yes | compiles, manifest merges; **not run on a device/emulator** |
| iOS | yes | **Kotlin/Swift not compiled; not run** |
| macOS | yes | bundle built, `Info.plist` URL type read; **opening a link not run** |
| Linux | relay yes; scheme registration only via Arch package/script | relay tested; **registration unverified** |
| Windows | relay yes; registration via script only | relay tested; **script unverified** |
| Web | no | n/a |

## Known limitations

- Nothing has been opened with a real `llamatik://` link on any OS yet.
- The `.deb` and `.msi` do not register the scheme on their own.
- The repository reader reads one page of up to 1000 tree entries.
- README text for the description is best effort.
- The import screen must stay open while downloading (leaving cancels).
- The imported model is not loaded automatically.
- `llamatik:` without `//` is rejected.

## Before merging

Run end to end on Android (`adb shell am start -a android.intent.action.VIEW -d "llamatik://open_from_hf?model=..."`),
iOS (`xcrun simctl openurl booted ...`) and macOS (`open "llamatik://..."`) using the commands in the docs.
