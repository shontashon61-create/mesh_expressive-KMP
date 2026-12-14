package ru.mesh.expressive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import ru.mesh.expressive.data.remote.IOSOAuthPresenter
import ru.mesh.expressive.data.remote.OAuthRedirectBus
import ru.mesh.expressive.data.remote.iosOAuthPresenter
import ru.mesh.expressive.ui.components.IOSDockFactory
import ru.mesh.expressive.ui.components.IOSNativeDock
import ru.mesh.expressive.ui.components.LocalNativeDock
import ru.mesh.expressive.ui.platform.iosEdgeSwipeBack
import ru.mesh.expressive.ui.platform.IOSWidgetStore
import ru.mesh.expressive.ui.platform.widgetStore

fun MainViewController(dockFactory: IOSDockFactory) = ComposeUIViewController {
    val dock = remember(dockFactory) { IOSNativeDock(dockFactory) }
    CompositionLocalProvider(LocalNativeDock provides dock) {
        Box(Modifier.fillMaxSize().iosEdgeSwipeBack()) {
            App()
        }
    }
}

fun setWidgetStore(store: IOSWidgetStore) {
    widgetStore = store
}

fun setOAuthPresenter(presenter: IOSOAuthPresenter) {
    iosOAuthPresenter = presenter
}

fun onIncomingUrl(url: String) {
    OAuthRedirectBus.emit(url)
}
