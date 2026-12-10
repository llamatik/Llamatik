# Opening models from Hugging Face ("Use this model" → Llamatik)

Llamatik registers the `llamatik://` link scheme so that a model page on Hugging Face can open the app and
offer to import that model.

## Link format

```
llamatik://open_from_hf?model=<owner/repository>[&file=<path inside the repository>]
```

| Parameter | Required | Meaning |
|---|---|---|
| `model` | yes | Hugging Face repository id, `owner/name` |
| `file`  | no  | A `.gguf` file in that repository (a path such as `Q4_K_M/model.gguf` is allowed) |

Examples:

```
llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF
llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF&file=Qwen3-4B-Q4_K_M.gguf
llamatik://open_from_hf?model=unsloth%2FQwen3-4B-Instruct-2507-GGUF&file=Qwen3-4B-Instruct-2507-Q4_K_M.gguf
```

Parameters are URL-decoded. This is exactly what Hugging Face's Local Apps entry produces
(`url.searchParams.set("model", model.id)`, `url.searchParams.set("file", filepath)`).

A link is untrusted input and is accepted only if all of this holds, otherwise the app says the link is not
valid and does nothing:

- scheme `llamatik`, route `open_from_hf`, and no other parameters than `model` and `file`, each at most once;
- `model` is a plausible repository id (`owner/name`, letters, digits, `.`, `_`, `-`);
- `file`, when present, is a relative path of safe characters (no `..`, no leading or doubled `/`, no `\`, no
  `:`) that ends in `.gguf`.

The link never contains a download address. The repository is read from Hugging Face's public API, the
file must be one the repository itself lists, and the download address is built from the two.

## What happens

1. The OS opens Llamatik (or hands the link to the running app). A link that arrives while the app starts is
   kept until the UI is ready; the same link twice in a row counts once.
2. Llamatik reads the repository (no account, no token): details, the model card's first paragraph, and the
   file list.
3. It shows an import screen: repository, description, license, architecture, size, the file, and whether it
   fits this device. If the link named no file, the GGUF files (quantizations) are listed and the one that
   suits the device is preselected.
4. **Nothing is downloaded until the user presses "Download model".** Then the existing downloader is used
   (resume, retries, split files). The download belongs to the app (`ModelImports`), not to the screen: it goes
   on if the screen is closed, shows its progress in the models list like any other download, and opening the
   same link again shows it. When it finishes the screen offers **Load model** or **Close**; the model is in
   the list either way and is only loaded if the user chooses to.
5. A model that is already installed shows "Open existing model" instead of a download button.

Not supported, with a clear message: repositories without GGUF files, vision projectors (`mmproj-*`) and
importance matrices, incomplete split models, gated repositories (they need an account and an accepted
agreement) and private repositories, and, for now, image, video and speech models.

## Platforms

| Platform | Status |
|---|---|
| Android | Implemented: intent filter on `MainActivity` (`singleTask`, `onCreate` and `onNewIntent`). Manifest merge and compile verified; **not yet run on a device**. |
| iOS | Implemented: `CFBundleURLTypes` and SwiftUI `onOpenURL`. **Not compiled or run here.** |
| macOS | Implemented: the packaged `.app` contains the URL type (verified in the built bundle) and the running app receives the "open URI" event. **Not run end to end.** |
| Windows | The app accepts the link as a command-line argument and passes it to a running instance. jpackage cannot register the protocol in the MSI, so the installed app registers it for the current user (`HKCU\Software\Classes\llamatik`) the first time it runs (`DesktopProtocolRegistration`); `packaging/windows/register-llamatik-protocol.ps1` does the same by hand. Unit-tested with a fake `reg`; **not run on Windows.** |
| Linux | Same argument handling. The Arch package registers the scheme (`packaging/arch/PKGBUILD`); jpackage cannot do it in the `.deb`, so the installed app writes `~/.local/share/applications/llamatik-url-handler.desktop` and runs `xdg-mime` the first time it runs; `packaging/linux/register-url-handler.sh` does it by hand. Unit-tested with a fake `xdg-mime`; **not run on Linux.** |
| Web | Not supported: a browser page cannot register a custom link scheme. |

### Desktop: one running copy

On Windows and Linux a link starts a new process. If Llamatik is already running, that process hands the link
over and exits, so a link does not open a second copy of the app with a second model in memory. This uses an
exclusive lock on `~/.llamatik/instance.lock` (released by the system when the process ends) and a small
file in `~/.llamatik/links/`, which the running app reads and deletes; a link not collected within two minutes
is dropped. Starting the app yourself, with no link, is unchanged.

## Testing locally

Android (device or emulator):

```bash
adb shell am start -a android.intent.action.VIEW \
  -d "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"
```

Try it with the app closed, in the background, and open on another screen. Put `&` in the URL inside quotes.

iOS Simulator:

```bash
xcrun simctl openurl booted "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"
```

macOS (after building or installing the app):

```bash
./gradlew :composeApp:createDistributable
open composeApp/build/compose/binaries/main/app/Llamatik.app
open "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"
# Launch Services learns about the scheme when the app is opened or installed. To check it:
/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister -dump | grep -i llamatik
```

Linux:

```bash
sh packaging/linux/register-url-handler.sh            # once, for a .deb install
xdg-open "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"
xdg-mime query default x-scheme-handler/llamatik
```

Windows (PowerShell):

```powershell
powershell -ExecutionPolicy Bypass -File packaging\windows\register-llamatik-protocol.ps1   # once
Start-Process "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"
```

Desktop, without installing, straight from Gradle: run the app, then (Windows or Linux) start it again with the
link as an argument, or (any system) hand a link to the running instance by creating a file:
`printf 'llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF' > ~/.llamatik/links/test.link`.

## Hugging Face registration

The app implements this entry for Hugging Face's Local Apps (it is not part of this repository):

```typescript
llamatik: {
    prettyLabel: "Llamatik",
    docsUrl: "https://llamatik.com",
    mainTask: "text-generation",
    displayOnModelPage: isLlamaCppGgufModel,
    deeplink: (model, filepath) => {
        const url = new URL("llamatik://open_from_hf");
        url.searchParams.set("model", model.id);
        if (filepath) url.searchParams.set("file", filepath);
        return url;
    },
},
```

## Code map

- `feature/deeplink/HuggingFaceLink.kt`: the strict parser. `IncomingLinks.kt`: the event router.
- `HuggingFaceRepository.kt`: reads a repository from the public API. `HuggingFaceImportPlanner.kt`: which GGUF
  files count, split models, the requested file, the suggestion for the device.
- `HuggingFaceImportViewModel.kt`, `HuggingFaceImportScreen.kt`, `ExternalLinkHandler.kt`: the workflow, the
  screen, and the root listener that opens it. `ModelImports.kt`: the app-wide download the screen watches. `ModelLibrary.kt` is the existing model store.
- Platform: `MainActivity.kt` and the manifest (Android), `iOSApp.swift` and `Info.plist` (iOS),
  `DesktopLinkRelay.kt` and `composeApp/.../Main.kt` (desktop), `composeApp/build.gradle.kts` (macOS URL type).
