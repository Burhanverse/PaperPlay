package io.max.paperplay.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Guardrail lint test: ensures common desktopApp and player code never references
 * Windows-specific classes or helpers directly outside their dedicated Windows host packages.
 */
class WindowsSeamLintTest {
    private val desktopForbidden = listOf(
        Regex("""\bWindows[A-Z]\w*"""),
        Regex("""\bTaskbarButtons\b"""),
        Regex("""\bBorderlessFullscreen\b"""),
        Regex("""\bMemoryTrim\b"""),
        Regex("""\bNativeDialogs\b"""),
        Regex("""explorer\.exe"""),
    )

    private fun locateRoot(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.isDirectory }
            ?: error("Could not locate any of ${candidates.toList()} from ${File(".").absolutePath}")

    @Test
    fun noDirectWindowsReferencesOutsideWindowsHostPackage() {
        val root = locateRoot("src/jvmMain/kotlin", "desktopApp/src/jvmMain/kotlin")
        val violations = mutableListOf<String>()

        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val rel = file.relativeTo(root).path.replace('\\', '/')
                if (rel.contains("/host/windows/")) return@forEach

                val lines = file.readLines()
                lines.forEachIndexed { idx, line ->
                    val t = line.trim()
                    if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/**")) return@forEachIndexed
                    // DesktopHost.kt is the single factory that instantiates WindowsHost().
                    if (rel.endsWith("/host/DesktopHost.kt") && (t.contains("WindowsHost()") || t.startsWith("import io.max.paperplay.desktop.host.windows.WindowsHost"))) {
                        return@forEachIndexed
                    }
                    for (pat in desktopForbidden) {
                        if (pat.containsMatchIn(line)) {
                            violations += "$rel:${idx + 1}: $t"
                        }
                    }
                }
            }

        assertTrue(
            violations.isEmpty(),
            "Found direct Windows references outside desktop/host/windows/:\n${violations.joinToString("\n")}",
        )
    }

    @Test
    fun noDirectWindowsOutputDeviceReferencesOutsideWindowsOutputBackend() {
        val root = locateRoot("../player/src/jvmMain/kotlin", "player/src/jvmMain/kotlin")
        val allowed = setOf(
            "io/max/paperplay/player/WindowsOutputDevice.kt",
            "io/max/paperplay/player/windows/WindowsOutputBackend.kt",
        )
        val pat = Regex("""\bWindowsOutputDevice\b""")
        val violations = mutableListOf<String>()

        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val rel = file.relativeTo(root).path.replace('\\', '/')
                if (rel in allowed) return@forEach
                file.readLines().forEachIndexed { idx, line ->
                    val t = line.trim()
                    if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/**")) return@forEachIndexed
                    if (pat.containsMatchIn(line)) {
                        violations += "$rel:${idx + 1}: $t"
                    }
                }
            }

        assertTrue(
            violations.isEmpty(),
            "Found direct WindowsOutputDevice references outside WindowsOutputBackend:\n${violations.joinToString("\n")}",
        )
    }
}
