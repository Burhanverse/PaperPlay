package io.max.paperplay.core.app

import io.max.paperplay.core.db.libraryDriver
import kotlin.test.Test
import kotlin.test.assertEquals

class SwapMainOwnerTest {
    @Test
    fun ownersTradePlacesAndOthersStay() {
        val d = libraryDriver()
        io.max.paperplay.core.db.LibraryDatabase(d)
        val remotes = listOf("plainOld", "bot:222:fromNew", "bot:333:fromThird", ACCOUNT_REMOTE, NETPLAY_REMOTE)
        for ((i, r) in remotes.withIndex()) {
            d.execute(null, "INSERT INTO songs (chat_id, message_id, unique_id, remote_id, title, artist, size, mime, file_name, date) VALUES (1, ?, ?, ?, 't', 'a', 1, 'audio/flac', 'f', 0)", 3) {
                bindLong(0, i.toLong()); bindString(1, "u$i"); bindString(2, r)
            }
        }
        swapMainOwner(d, newMainId = 222, oldMainId = 111)
        val after = d.executeQuery(null, "SELECT remote_id FROM songs ORDER BY message_id", { c ->
            val out = ArrayList<String>()
            while (c.next().value) out += c.getString(0)!!
            app.cash.sqldelight.db.QueryResult.Value(out)
        }, 0).value
        assertEquals(listOf("bot:111:plainOld", "fromNew", "bot:333:fromThird", ACCOUNT_REMOTE, NETPLAY_REMOTE), after)
    }
}
