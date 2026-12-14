import SwiftUI
import ComposeApp

@main
struct iOSApp: App {
    var body: some Scene {
        WindowGroup {
            // Login callbacks belong exclusively to ASWebAuthenticationSession.
            ContentView()
        }
    }
}
