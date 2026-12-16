package ru.mesh.expressive.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.lifecycle.viewModelScope
import com.russhwolf.settings.PreferencesSettings
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.data.model.PrivacyModeConfig
import ru.mesh.expressive.data.repository.MeshRepository
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel

class PrivacyHomeworkDetailsTest {
    @Test fun masksTheWholeSheetUntilExplicitlyRevealed() = runBlocking {
        val prefs = Preferences.userRoot().node("mesh-privacy-test-" + UUID.randomUUID())
        try {
            val session = SessionManager(PreferencesSettings(prefs))
            session.isAutoUpdatesAndCounterEnabled = false
            withContext(Dispatchers.Main) {
                val vm = MeshMainViewModel(MeshRepository(session), session)
                try {
                    val noAuth = "synthetic-state"
                    session.oauthState = noAuth
                    assertFalse(vm.handleAuthDeepLink("dnevnik-mes://oauth2redirect-region?code=unused"))
                    assertFalse(vm.handleAuthDeepLink("dnevnik-mes://oauth2redirect-region?code=unused&state=other"))
                    val overlay = DesktopSheetOverlayState()
                    ImageComposeScene(390, 844, Density(1f)) {
                        MaterialTheme {
                            CompositionLocalProvider(
                                LocalDesktopSheetOverlay provides overlay,
                                LocalPrivacyMode provides PrivacyModeConfig(isEnabled = true, hideHomework = true)
                            ) {
                                HomeworkDetailBottomSheet(vm)
                                DesktopSheetOverlayHost(overlay)
                            }
                        }
                    }.use { scene ->
                        var now = 0L
                        suspend fun frame(): ByteArray {
                            // Let StateFlow collectors and the nested sheet's effects run on Main.
                            repeat(5) {
                                delay(8)
                                now += 1_000_000_000L
                                Snapshot.sendApplyNotifications()
                                scene.render(now).close()
                            }
                            now += 1_000_000_000L
                            return scene.render(now).use { it.encodeToData()!!.bytes }
                        }
                        val blank = frame()
                        vm.openHomeworkDetails(HomeworkItem(id = "unit-a", subject = "Первое", description = "Тестовое содержание А"))
                        val hiddenFirst = frame()
                        assertFalse(blank.contentEquals(hiddenFirst))
                        vm.openHomeworkDetails(HomeworkItem(id = "unit-b", subject = "Другое", description = "Иное содержание Б"))
                        val hiddenNext = frame()
                        assertContentEquals(hiddenFirst, hiddenNext)
                        val reveal = Offset(195f, 798f)
                        scene.sendPointerEvent(PointerEventType.Press, reveal, type = PointerType.Touch)
                        frame()
                        scene.sendPointerEvent(PointerEventType.Release, reveal, type = PointerType.Touch)
                        assertFalse(hiddenNext.contentEquals(frame()))
                        vm.openHomeworkDetails(HomeworkItem(id = "unit-c", subject = "Третье", description = "Содержание В"))
                        assertContentEquals(hiddenFirst, frame())
                    }
                } finally {
                    vm.viewModelScope.cancel()
                }
            }
        } finally {
            prefs.removeNode()
        }
    }
}
