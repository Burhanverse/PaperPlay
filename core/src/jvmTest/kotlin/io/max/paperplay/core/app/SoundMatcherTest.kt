package io.max.paperplay.core.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SoundMatcherTest {
    private fun hit(s: String) = SoundMatcher.bestHit(Json.parseToJsonElement(s) as JsonObject)

    @Test
    fun takesSureRecordingWithMostReleasesAndItsAlbum() {
        val h = hit(
            """{"status":"ok","results":[{"score":0.93,"recordings":[
              {"title":"DNA (Remix)","artists":[{"name":"BTS"}],"releasegroups":[{"title":"R","type":"Single"}]},
              {"title":"DNA","artists":[{"name":"BTS","joinphrase":" & "},{"name":"Guest"}],"releasegroups":[
                {"title":"Hits","type":"Album","secondarytypes":["Compilation"]},
                {"title":"DNA","type":"Single"},{"title":"Love Yourself","type":"Album"}]}]}]}""",
        )!!
        assertEquals("DNA", h.title)
        assertEquals("BTS & Guest", h.artist)
        assertEquals("Love Yourself", h.album)
    }

    @Test
    fun unsureOrEmptyIsNoHit() {
        assertNull(hit("""{"status":"ok","results":[{"score":0.6,"recordings":[{"title":"X","artists":[{"name":"Y"}]}]}]}"""))
        assertNull(hit("""{"status":"ok","results":[{"score":0.99}]}"""))
    }
}
