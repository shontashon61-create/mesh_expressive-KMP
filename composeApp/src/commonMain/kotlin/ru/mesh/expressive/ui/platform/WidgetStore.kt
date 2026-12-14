package ru.mesh.expressive.ui.platform

/** Installed by the native host before the first composition. Absent on desktop and Android. */
interface IOSWidgetStore {
    fun checkStorage(): String
    fun publish(payload: String?)
}

internal var widgetStore: IOSWidgetStore? = null
