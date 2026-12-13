import ComposeApp
import SwiftUI
import UIKit

final class NativeDockFactory: NSObject, @preconcurrency IOSDockFactory {
    var supportsLiquidGlass: Bool {
#if compiler(>=6.2)
        if #available(iOS 26, *) { return true }
#endif
        return false
    }

    @MainActor
    func makeDock() -> UIViewController {
        let controller = TransparentHostingController(rootView: NativeDockView())
        controller.view.backgroundColor = .clear
        return controller
    }

    @MainActor
    func updateDock(controller: UIViewController, state: IOSDockState, actions: IOSDockActions) {
        guard let controller = controller as? TransparentHostingController<NativeDockView> else { return }
        // The dock must follow the APP theme, not the system one: with a dark app theme on a
        // light system the Compose interop container drew a white box behind the dock.
        controller.overrideUserInterfaceStyle = state.darkTheme ? .dark : .light
        controller.rootView = NativeDockView(state: state, actions: actions)
        controller.clearBackgrounds()
    }
}

/// Hosting controller that keeps itself and its plain UIKit wrappers transparent.
final class TransparentHostingController<Content: View>: UIHostingController<Content> {
    override func viewDidLoad() {
        super.viewDidLoad()
        clearBackgrounds()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        clearBackgrounds()
    }

    func clearBackgrounds() {
        if #available(iOS 16.4, *) {
            // Stop SwiftUI from extending the dock under the home indicator area.
            safeAreaRegions = []
        }
        view.isOpaque = false
        view.backgroundColor = .clear
        view.layer.backgroundColor = UIColor.clear.cgColor
        // Only the two nearest wrappers, and only plain UIView (never Compose's own views).
        var parent = view.superview
        var depth = 0
        while let current = parent, depth < 2, type(of: current) == UIView.self {
            current.isOpaque = false
            current.backgroundColor = .clear
            parent = current.superview
            depth += 1
        }
    }
}

private struct NativeDockView: View {
    var state: IOSDockState? = nil
    var actions: IOSDockActions? = nil

    var body: some View {
        if let state, let actions {
            let tabs = (0..<state.tabCount).map { index in
                DockTab(
                    id: state.tabId(index: Int32(index)),
                    title: state.tabTitle(index: Int32(index)),
                    symbol: state.tabSymbol(index: Int32(index))
                )
            }
            HStack(spacing: 2) {
                ForEach(tabs) { tab in
                    let selected = state.selectedId == tab.id
                    Button {
                        actions.selectTab(id: tab.id)
                    } label: {
                        VStack(spacing: 3) {
                            Image(systemName: tab.symbol)
                                .font(.system(size: 20, weight: selected ? .semibold : .regular))
                                .accessibilityHidden(true)
                            Text(tab.title)
                                .font(.caption2)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                        .foregroundStyle(selected ? selectedTint : Color.secondary)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background {
                            if selected {
                                RoundedRectangle(cornerRadius: 16)
                                    .fill(selectedTint.opacity(0.12))
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .accessibilityLabel(Text(tab.title))
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
                if state.showsSearch {
                    Button {
                        actions.openSearch()
                    } label: {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 20, weight: .medium))
                            .foregroundStyle(Color.secondary)
                            .frame(width: 44)
                            .frame(maxHeight: .infinity)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Поиск")
                }
            }
            .buttonStyle(.plain)
            .padding(5)
            .modifier(DockBackground(glass: state.liquidGlass, opacity: Double(state.opacity)))
            .environment(\.colorScheme, state.darkTheme ? .dark : .light)
            // Compose cuts a transparent hole for this view and the window colour (white) shows
            // through the corners of the dock capsule. Fill our own frame with the app background.
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(hostColor(state.backgroundArgb))
        }
    }

    private func hostColor(_ argb: Int32) -> Color {
        let value = UInt32(bitPattern: argb)
        return Color(
            .sRGB,
            red: Double((value >> 16) & 0xFF) / 255.0,
            green: Double((value >> 8) & 0xFF) / 255.0,
            blue: Double(value & 0xFF) / 255.0,
            opacity: 1.0
        )
    }

    private var selectedTint: Color {
        state?.monochrome == true ? (state?.darkTheme == true ? .white : .black) : .accentColor
    }
}

private struct DockTab: Identifiable {
    let id: String
    let title: String
    let symbol: String
}

private struct DockBackground: ViewModifier {
    let glass: Bool
    let opacity: Double
    private let shape = RoundedRectangle(cornerRadius: 22)

    @ViewBuilder
    func body(content: Content) -> some View {
#if compiler(>=6.2)
        if #available(iOS 26, *), glass {
            content.glassEffect(.regular, in: shape)
        } else {
            classicBackground(content)
        }
#else
        classicBackground(content)
#endif
    }

    private func classicBackground(_ content: Content) -> some View {
        content
            .background {
                shape.fill(Color(uiColor: .secondarySystemGroupedBackground).opacity(opacity))
            }
            .overlay {
                shape.strokeBorder(Color.primary.opacity(0.09))
                    .allowsHitTesting(false)
            }
    }
}
