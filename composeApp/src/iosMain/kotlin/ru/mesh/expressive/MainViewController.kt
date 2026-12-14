package ru.mesh.expressive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import ru.mesh.expressive.data.remote.IOSOAuthPresenter
import ru.mesh.expressive.data.remote.iosOAuthPresenter
import ru.mesh.expressive.data.remote.iosSystemWindow
import ru.mesh.expressive.data.remote.openOAuthSession
import ru.mesh.expressive.ui.platform.iosEdgeSwipeBack
import ru.mesh.expressive.ui.theme.SeasonMotionHost

fun MainViewController() = ComposeUIViewController {
    Box(Modifier.fillMaxSize().iosEdgeSwipeBack()) {
        SeasonMotionHost { App() }
    }
}

fun setOAuthPresenter(presenter: IOSOAuthPresenter) {
    iosOAuthPresenter = presenter
    iosSystemWindow = ::openOAuthSession
}
