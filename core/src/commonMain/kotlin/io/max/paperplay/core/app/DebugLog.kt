package io.max.paperplay.core.app

import kotlin.concurrent.Volatile

/**
 * The full debug log: every Telegram request and answer, every song lookup and why it failed. Off by default (it is a lot of
 * lines); the owner turns it on in the Activity log. The app sets [sink] so the lines reach the Activity log and the log file.
 */
object DebugLog {
    @Volatile var on = false
    @Volatile var sink: (tag: String, message: String) -> Unit = { _, _ -> }

    fun log(tag: String, message: String) { if (on) sink(tag, message) }
}
