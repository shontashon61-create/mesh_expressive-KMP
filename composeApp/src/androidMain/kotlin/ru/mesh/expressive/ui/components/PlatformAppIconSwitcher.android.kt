package ru.mesh.expressive.ui.components

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap

private class AndroidPlatformAppIconSwitcher(
    private val context: Context
) : PlatformAppIconSwitcher {

    // Some distributions ship without the alternate launchers and their artwork.
    override val isSupported: Boolean = PlatformAppIconOption.entries.all { option ->
        runCatching {
            context.packageManager.getActivityInfo(
                ComponentName(context.packageName, option.aliasClassName),
                PackageManager.MATCH_DISABLED_COMPONENTS
            )
            context.resources.getIdentifier(option.mipmapName, "mipmap", context.packageName) != 0
        }.getOrDefault(false)
    }

    override fun getActiveIcon(): PlatformAppIconOption {
        val pm = context.packageManager
        val pkg = context.packageName
        for (option in PlatformAppIconOption.entries) {
            val state = runCatching {
                pm.getComponentEnabledSetting(ComponentName(pkg, option.aliasClassName))
            }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return option
            }
        }
        return PlatformAppIconOption.DEFAULT
    }

    override fun setAppIcon(option: PlatformAppIconOption): Boolean {
        if (!isSupported) return false
        val current = getActiveIcon()
        if (current == option) return false

        val pm = context.packageManager
        val pkg = context.packageName
        return runCatching {
            pm.setComponentEnabledSetting(
                ComponentName(pkg, option.aliasClassName),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            for (other in PlatformAppIconOption.entries) {
                if (other != option) {
                    pm.setComponentEnabledSetting(
                        ComponentName(pkg, other.aliasClassName),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
            true
        }.getOrDefault(false)
    }

    @Composable
    override fun IconPreview(option: PlatformAppIconOption, modifier: Modifier) {
        val bitmap = remember(option) {
            val resId = context.resources.getIdentifier(option.mipmapName, "mipmap", context.packageName)
            if (resId != 0) {
                ContextCompat.getDrawable(context, resId)
                    ?.toBitmap(width = 160, height = 160)
                    ?.asImageBitmap()
            } else {
                null
            }
        }
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = option.title,
                contentScale = ContentScale.Crop,
                modifier = modifier
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Apps,
                contentDescription = option.title,
                tint = MaterialTheme.colorScheme.primary,
                modifier = modifier
            )
        }
    }
}

@Composable
actual fun rememberPlatformAppIconSwitcher(): PlatformAppIconSwitcher {
    val context = LocalContext.current
    return remember(context) { AndroidPlatformAppIconSwitcher(context) }
}
