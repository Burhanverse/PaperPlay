package io.max.paperplay.ui

actual fun listOutputDevices(): List<Pair<String, String>> = emptyList()

actual fun defaultOutputLabel(): String = "System default"

actual fun bitPerfectHardwareUnavailable(): String? = null

actual fun isLinuxDesktopPlatform(): Boolean = false

actual fun supportsTaskbarButtons(): Boolean = false

actual fun mpvEngineSubtitle(): String = ""
