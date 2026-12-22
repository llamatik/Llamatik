import SwiftUI
import shared

@main
struct iOSApp: App {

    init() {
        HelperKt.doInitKoin()
        ReviewEntryPoint.shared.notifyAppLaunched()
    }

    var body: some Scene {
        WindowGroup {
            // Compose draws edge to edge and applies the safe-area / keyboard insets itself
            // (status bar, home indicator). If SwiftUI also insets the view, the theme stops short of
            // the screen edges and Compose sees zero insets, which skews the bars' padding.
            ContentView()
                .ignoresSafeArea(.all)
                // "Use this model, Llamatik" on Hugging Face. A Universal Link
                // (https://www.llamatik.com/open_from_hf?model=...) or the app's own scheme
                // (llamatik://open_from_hf?model=...). The shared code validates the link and keeps it
                // until the UI is ready, so this is safe on a cold start and when the app is already open.
                .onOpenURL { url in
                    _ = IncomingLinks.shared.handle(rawLink: url.absoluteString)
                }
                // A Universal Link also arrives as a "browsing the web" activity. Both callbacks can report
                // the same opening; the shared router counts an identical link in a row once.
                .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                    if let url = activity.webpageURL {
                        _ = IncomingLinks.shared.handle(rawLink: url.absoluteString)
                    }
                }
        }
    }
}
