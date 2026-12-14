import SwiftUI
import UIKit
import ComposeApp

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.setWidgetStore(store: WidgetBridge())
        MainViewControllerKt.setOAuthPresenter(presenter: OAuthPresenter.shared)
        return MainViewControllerKt.MainViewController(dockFactory: NativeDockFactory())
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    var body: some View {
        ComposeView()
            .ignoresSafeArea(.all)
    }
}
