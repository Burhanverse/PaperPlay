package io.max.paperplay.core.telegram

import org.junit.Assume
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Loads the real tdjson library; no network, login or tokens. Skipped visibly when absent. */
class TdJsonNativeSmokeTest {
    @Test fun executeGetOptionVersion() {
        val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")
        val libName = if (isWindows) "tdjson.dll" else "libtdjson.so"
        val dir = listOfNotNull(
            System.getenv("PAPERPLAY_TDLIB"),
            System.getProperty("tdlib.dir"),
            "desktopApp/third_party/tdlib",
            "../desktopApp/third_party/tdlib",
            "native",
            "../native",
        ).map(::File).firstOrNull { File(it, libName).exists() }

        Assume.assumeTrue("TDLib native library ($libName) not found; set PAPERPLAY_TDLIB", dir != null)
        System.setProperty("jna.library.path", dir!!.absolutePath)
        val out = TdJsonNative.execute("""{"@type":"getOption","name":"version"}""")
        val commitOut = TdJsonNative.execute("""{"@type":"getOption","name":"commit_hash"}""")
        println("TDLib getOption version=$out commit_hash=$commitOut")
        assertTrue(out != null && "1.8.70" in out, out)
        assertTrue(commitOut != null && "optionValueString" in commitOut, commitOut)
    }
}
