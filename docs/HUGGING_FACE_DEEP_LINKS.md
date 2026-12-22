# Opening models from Hugging Face ("Use this model" → Llamatik)

A model page on Hugging Face can open Llamatik with the model ready to review:

```
https://www.llamatik.com/open_from_hf?model=<owner/repository>[&file=<path inside the repository>]
```

- **Android and iOS** open the app directly for this address once the domain is verified (Android App Links,
  iOS Universal Links). Until then, and when the app is not installed, the address opens a web page.
- **Everywhere else** (desktop, browsers) the address opens that web page. It shows the model, an **Open in
  Llamatik** button that uses the app's own `llamatik://` address, and a download link for the app.

The same request also works as `llamatik://open_from_hf?model=...`, which the web page uses and which the
desktop apps register.

## Status at a glance

| Part | State |
|---|---|
| Shared parser, import screen, background download | Implemented and unit-tested |
| Android intent filter (`autoVerify`) | Implemented; the merged manifest was checked. **Not verified by Android:** needs `assetlinks.json` with the signing fingerprints (not available in the repository) and a device. |
| iOS Associated Domains entitlement and callbacks | Implemented; Kotlin compiles, Swift syntax checked. **Not run on a device:** needs the deployed file, the capability on the App ID, and a signed build. |
| macOS Universal Links | **Not supported** by the current packaging. The web page and `llamatik://` are the supported route. |
| Windows and Linux | Web page plus `llamatik://` registered by the installed app. Registration unit-tested, **not run on Windows or Linux.** |
| Website page and association files | Built and checked locally. **Not deployed or verified on `www.llamatik.com`.** |

Nothing in this table claims that a verified link works on a device. See [Manual verification](#manual-verification).

## Link format

| Parameter | Required | Meaning |
|---|---|---|
| `model` | yes | Hugging Face repository id, `owner/name` |
| `file`  | no  | A `.gguf` file in that repository (a path such as `Q4_K_M/model.gguf` is allowed) |

```
https://www.llamatik.com/open_from_hf?model=Qwen/Qwen3-4B-GGUF
https://www.llamatik.com/open_from_hf?model=Qwen/Qwen3-4B-GGUF&file=Qwen3-4B-Q4_K_M.gguf
https://www.llamatik.com/open_from_hf?model=unsloth%2FQwen3-4B-Instruct-2507-GGUF&file=Qwen3-4B-Instruct-2507-Q4_K_M.gguf
llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF
```

Parameters are URL-decoded. This is what Hugging Face's Local Apps entry produces
(`url.searchParams.set("model", model.id)`, `url.searchParams.set("file", filepath)`).

A link is untrusted input and is accepted only if all of this holds, otherwise the app says the link is not
valid and does nothing:

- the scheme is `https` and the host is exactly `www.llamatik.com` (no port, no user name, not `llamatik.com`
  and not a look-alike), or the scheme is `llamatik`;
- the path is exactly `/open_from_hf` (no trailing slash, no extra or encoded segments);
- there are no parameters other than `model` and `file`, each at most once;
- `model` is a plausible repository id (`owner/name`, letters, digits, `.`, `_`, `-`);
- `file`, when present, is a relative path of safe characters (no `..`, no leading or doubled `/`, no `\`, no
  `:`) that ends in `.gguf`;
- the link has at most 2,048 characters and no control characters.

The link never contains a download address. The repository is read from Hugging Face's public API, the file
must be one the repository itself lists, and the download address is built from the two.

## What happens in the app

1. The system opens Llamatik (or hands the link to the running app). A link that arrives while the app starts
   is kept until the UI is ready; the same link twice in a row counts once (iOS can report a Universal Link
   through two callbacks).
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

| Platform | How a link reaches the app | State |
|---|---|---|
| Android | Verified App Link for `https://www.llamatik.com/open_from_hf` (`autoVerify`), plus the `llamatik://` scheme. `MainActivity` is `singleTask` and handles `onCreate` and `onNewIntent`. | The `llamatik://` route was run on a device. The App Link needs verification, see below. |
| iOS | Universal Link (`applinks:www.llamatik.com` entitlement, `onOpenURL` and `onContinueUserActivity`) plus the `llamatik://` scheme. | Kotlin compiles; Swift syntax checked; **not built or run**. |
| macOS | The web page, then `llamatik://` (URL type in the packaged `Info.plist`, "open URI" event). | `llamatik://` bundle checked; Universal Links not supported, see below. |
| Windows | The web page, then `llamatik://`. The installed app registers the scheme for the current user (`HKCU\Software\Classes\llamatik`) on first run (`DesktopProtocolRegistration`); `packaging/windows/register-llamatik-protocol.ps1` does it by hand. | Unit-tested with a fake `reg`; **not run on Windows.** |
| Linux | The web page, then `llamatik://`. The Arch package registers the scheme; the installed app writes a `.desktop` handler and runs `xdg-mime` on first run; `packaging/linux/register-url-handler.sh` does it by hand. | Unit-tested with a fake `xdg-mime`; **not run on Linux.** |
| Web app | Not supported: a browser page cannot register a link scheme. | n/a |

### macOS: why not Universal Links

Universal Links on macOS need the Associated Domains entitlement, which Apple only honors for an app signed
with a provisioning profile that includes it, and the app must be launched from that signed bundle. The desktop
app is packaged with jpackage through Compose Multiplatform; the project has no Developer ID signing,
notarization or provisioning profile configured, so a Universal Link cannot be verified for it. Claiming it would
be wrong, so on macOS the https address opens the web page and **Open in Llamatik** uses `llamatik://`.

To add it later: sign with a Developer ID certificate, create a provisioning profile with Associated Domains for
the macOS bundle id, set Compose's `macOS { signing { ... }; provisioningProfile.set(...);
entitlementsFile.set(...) }` with `com.apple.developer.associated-domains = applinks:www.llamatik.com`, notarize,
and add the macOS app id to `apple-app-site-association`. Verify with a notarized build, not a development run.

### Desktop: one running copy

On Windows and Linux a link starts a new process. If Llamatik is already running, that process hands the link
over and exits, so a link does not open a second copy of the app with a second model in memory. This uses an
exclusive lock on `~/.llamatik/instance.lock` (released by the system when the process ends) and a small
file in `~/.llamatik/links/`, which the running app reads and deletes; a link not collected within two minutes
is dropped. Starting the app yourself, with no link, is unchanged.

## The website (`homepage/`)

- **`/open_from_hf`** is a static page (`layouts/openhf`, `content/<lang>/open_from_hf.md`, `static/js/open-from-hf.js`).
  In English it is the file `open_from_hf.html`, so GitHub Pages serves `/open_from_hf` itself, without
  redirecting to a folder. The other 11 languages are at `/<lang>/open_from_hf/`; the language menu keeps
  `model` and `file`.
- The script reads the address in the browser, applies the same rules as the app, and shows the repository and
  file (set with `textContent`, never as HTML). An invalid or missing model shows an explanation instead.
- **Open in Llamatik** is a plain link to `llamatik://open_from_hf?...`. The page never opens it by itself and
  never redirects.
- **Get Llamatik** goes to the download page with the same `model` and `file`; Google Play and App Store buttons
  are there too. **View on Hugging Face** links back to the repository.
- No analytics, no third-party scripts, no network request from the page. The page is `noindex` and sends no
  referrer.
- `static/.well-known/assetlinks.json` and `static/.well-known/apple-app-site-association` are copied to the site
  root by Hugo.

## Missing before this can work on a device

1. **Android fingerprints.** `assetlinks.json` lists `com.llamatik.app.android` with an empty
   `sha256_cert_fingerprints` list, because the signing certificates are not in the repository. Add the SHA-256
   of every certificate that signs a build users install:
   - **Play App Signing** (the one users get from Google Play): Play Console → your app → Test and release →
     App integrity → App signing → *App signing key certificate* → SHA-256.
   - **Upload key** (only for builds you sideload or install from an internal-sharing build signed with it):
     `keytool -list -v -keystore <upload keystore> -alias <alias>`.
   - **Debug builds** (to test on your own device): `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android`.

   Use the form `AA:BB:...` (32 pairs). Commit them to `homepage/static/.well-known/assetlinks.json`.
2. **iOS capability.** Enable *Associated Domains* for the App ID `com.llamatik.app.ios` (team `Q4JA6W59LT`) in
   the Apple Developer portal, or let Xcode's automatic signing do it. The entitlement file is in the project.
3. **Deploy**, then run the checks below against the live domain.
4. `llamatik.com` (without `www`) redirects to `www.llamatik.com`; only `www` is associated and accepted.

## Manual verification

None of these can be replaced by running a unit test or by `adb shell am start`, which starts the activity
whether or not Android verified the domain.

### Website, after deploying

```bash
python3 homepage/tests/check-site.py --url https://www.llamatik.com
```

It checks that `/open_from_hf` and both association files answer `200` without a redirect, that the JSON is valid,
that the Android package and the Apple Team ID and bundle id match the projects, and it reports a missing
fingerprint as pending. Content types are reported: GitHub Pages decides them, and Apple's CDN is the final judge:

```bash
curl -s https://app-site-association.cdn-apple.com/a/v1/www.llamatik.com
```

The deployment workflow runs the same script after publishing (it reports, it does not fail the deploy).
GitHub Pages can leave hidden folders such as `.well-known` out of the published artifact; if the checks show
`404`, that is the cause and the workflow needs another publishing method.

### Android

```bash
# The link, as a browser sends it
adb shell am start -a android.intent.action.VIEW \
  -d "https://www.llamatik.com/open_from_hf?model=Qwen/Qwen3-4B-GGUF"

# The custom scheme
adb shell am start -a android.intent.action.VIEW \
  -d "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"

# Did Android verify the domain? (Android 12 and later)
adb shell pm get-app-links com.llamatik.app.android
adb shell pm verify-app-links --re-verify com.llamatik.app.android      # ask it to retry after deploying
adb shell dumpsys package domain-preferred-apps                         # older, still useful on some builds
```

`pm get-app-links` must show `www.llamatik.com: verified` for the app. If it says `none` or `legacy_failure`,
the file is missing, not reachable without redirects, or the installed build's certificate is not listed. Opening
the link from `adb shell am start` proves nothing: do the test by tapping the link in a browser or messaging
app on a real device with the app installed from a build whose certificate is in the file.

### iOS

Use a physical device and a build signed with the team that owns the App ID. Install it, then tap the link in
Notes or Messages (typing it in Safari's address bar does not trigger Universal Links; a long press on the link
offers "Open in Llamatik"). Check the entitlement and file first:

```bash
codesign -d --entitlements - /path/to/Llamatik.app | grep -A2 associated-domains
curl -si https://www.llamatik.com/.well-known/apple-app-site-association | head -20
```

Then in Settings → Developer → Universal Links → Diagnostics (a device with a developer build), enter the
link. The simulator can also test the callback: `xcrun simctl openurl booted "https://www.llamatik.com/open_from_hf?model=Qwen/Qwen3-4B-GGUF"`
opens Safari, not the app, on a simulator without the verified association.

### macOS, Windows, Linux

```bash
open "https://www.llamatik.com/open_from_hf?model=Qwen/Qwen3-4B-GGUF"        # the web page, then Open in Llamatik
open "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"                        # the app (after building or installing it)
xdg-open "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"                    # Linux
xdg-mime query default x-scheme-handler/llamatik                               # Linux: which app handles it
```

```powershell
Start-Process "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"               # Windows
```

macOS, after `./gradlew :composeApp:createDistributable`, open the app once so Launch Services learns the scheme:
`open composeApp/build/compose/binaries/main/app/Llamatik.app`.
Without installing, from Gradle: run the app, then hand a link to the running instance:
`printf 'llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF' > ~/.llamatik/links/test.link`.

### Automated checks

```bash
./gradlew :shared:jvmTest                         # parser, router, planner, workflow, relay, configuration
node --test homepage/tests/open-from-hf.test.js   # the landing page's parser
hugo --source homepage --destination /tmp/hp && python3 homepage/tests/check-site.py --dir /tmp/hp
```

`DeepLinkConfigurationTest` reads the real manifest, entitlements, Xcode project and association files and checks
that the host, path, package, bundle id and Team ID agree with each other.

## Hugging Face registration

The app implements this entry for Hugging Face's Local Apps (it is not part of this repository):

```typescript
llamatik: {
    prettyLabel: "Llamatik",
    docsUrl: "https://www.llamatik.com",
    mainTask: "text-generation",
    displayOnModelPage: isLlamaCppGgufModel,
    deeplink: (model, filepath) => {
        const url = new URL("https://www.llamatik.com/open_from_hf");
        url.searchParams.set("model", model.id);
        if (filepath) url.searchParams.set("file", filepath);
        return url;
    },
},
```

## Code map

- `shared/.../feature/deeplink/HuggingFaceLink.kt`: the strict parser (both address forms). `IncomingLinks.kt`: the
  event router that holds links until the UI is ready.
- `HuggingFaceRepository.kt`: reads a repository from the public API. `HuggingFaceImportPlanner.kt`: which GGUF
  files count, split models, the requested file, the suggestion for the device.
- `HuggingFaceImportViewModel.kt`, `HuggingFaceImportScreen.kt`, `ExternalLinkHandler.kt`: the workflow, the
  screen, and the root listener that opens it. `ModelImports.kt`: the app-wide download the screen watches.
  `ModelLibrary.kt` is the existing model store.
- Android: `AndroidManifest.xml`, `MainActivity.kt`. iOS: `iosApp/Llamatik.entitlements`,
  `LlamatikDebug.entitlements`, `iOSApp.swift`, `Info.plist`. Desktop: `DesktopLinkRelay.kt`,
  `DesktopProtocolRegistration.kt`, `composeApp/.../Main.kt`, `composeApp/build.gradle.kts` (macOS URL type).
- Website: `homepage/layouts/openhf`, `homepage/content/*/open_from_hf.md`, `homepage/static/js/open-from-hf.js`,
  `homepage/static/.well-known/*`, `homepage/tests`.
