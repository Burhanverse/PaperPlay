package io.max.paperplay.core.app

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class SongStoreTest {
    @Test
    fun onlyTheTelegramDownloadFoldersCountAsSongStores() {
        val root = Files.createTempDirectory("pp-songs").toFile().apply { deleteOnExit() }
        // Logins, the library and anything of the person's in a chosen folder must never be taken for songs.
        for (name in listOf("td_files", "user_td_files", "td_extra_files_7", "td", "user_td", "td_extra_7", "covers", "My music")) java.io.File(root, name).mkdirs()
        java.io.File(root, "td_files.txt").writeText("x")
        assertEquals(listOf("td_extra_files_7", "td_files", "user_td_files"), songStoreFolders(root.path).map { it.name }.sorted())
        root.deleteRecursively()
    }
}
