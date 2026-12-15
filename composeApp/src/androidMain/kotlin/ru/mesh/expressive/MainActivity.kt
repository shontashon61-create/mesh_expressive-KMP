package ru.mesh.expressive

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.FileProvider
import ru.mesh.expressive.data.remote.AndroidPlatformHolder
import ru.mesh.expressive.data.remote.OAuthRedirectBus
import ru.mesh.expressive.ui.platform.initAndroidFileOps
import ru.mesh.expressive.util.initAndroidPlatformUtils

class MeshFileProvider : FileProvider()

internal fun Uri.isMeshCallback(): Boolean = when (scheme) {
    "dnevnik-mes" -> host in setOf("oauth2redirect", "oauth2redirect-region", "authRegionRedirect")
    "diary-po" -> host == "oauth2redirect"
    "dnevnik-myschool" -> host == "authRegionRedirect"
    "gosuslugi-school" -> host == "delegatedauth"
    else -> false
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AndroidPlatformHolder.appContext = applicationContext
        initAndroidPlatformUtils(applicationContext)
        initAndroidFileOps(applicationContext)
        if (savedInstanceState == null) forwardCallback(intent)
        setContent {
            App()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forwardCallback(intent)
    }

    private fun forwardCallback(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        // The ViewModel checks the outstanding OAuth state before accepting this callback.
        if (uri.isMeshCallback()) OAuthRedirectBus.emit(uri.toString())
    }
}
