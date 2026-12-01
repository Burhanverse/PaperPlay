package io.max.paperplay.ui.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsNavigationTest {

    private fun searchHits(query: String): List<SettingHit> {
        val q = query.lowercase()
        return settingHits.filter { q in "${it.title} ${it.extra}".lowercase() }
    }

    private fun searchCategories(query: String): List<Category> {
        val q = query.lowercase()
        return categories.filter { q in "${it.title} ${it.subtitle} ${it.keywords}".lowercase() }
    }

    @Test
    fun glassRemovedFromTopLevelLookCategories() {
        assertFalse(categories.any { it.id == "glass" }, "glass should not be a top-level category")
        val lookIds = categories.filter { it.group == CategoryGroup.Look }.map { it.id }
        assertEquals(listOf("style"), lookIds)
    }

    @Test
    fun glassSubPageResolvesRouteAndTitle() {
        assertEquals(SettingsRoute.Glass, SettingsRoute.fromId("glass"))
        assertEquals("Glass", subTitles["glass"])
        assertEquals("Glass", resolveSettingsTitle("glass"))
    }

    @Test
    fun everyCategoryHasValidRouteAndTitle() {
        for (category in categories) {
            val route = SettingsRoute.fromId(category.id)
            assertNotNull(route, "Missing SettingsRoute for category '${category.id}'")
            assertEquals(category.title, resolveSettingsTitle(category.id))
        }
    }

    @Test
    fun everySettingHitHasValidRouteAndNonBlankTitle() {
        for (hit in settingHits) {
            val route = SettingsRoute.fromId(hit.page)
            assertNotNull(route, "Missing SettingsRoute for settingHit '${hit.title}' -> '${hit.page}'")
            val title = resolveSettingsTitle(hit.page)
            assertNotNull(title, "Missing resolved title for page '${hit.page}' (hit '${hit.title}')")
            assertTrue(title.isNotBlank(), "Blank resolved title for page '${hit.page}' (hit '${hit.title}')")
        }
    }

    @Test
    fun searchFindsGlassViaOptionsAndAppearanceCategory() {
        for (query in listOf("glass", "blur", "frosted")) {
            val glassHits = searchHits(query).filter { it.page == "glass" }
            assertTrue(glassHits.isNotEmpty(), "Expected glass settingHits for query '$query'")
            for (hit in glassHits) {
                assertEquals("Glass", resolveSettingsTitle(hit.page))
            }
        }

        val blurHits = searchHits("blur").filter { it.page == "glass" }
        assertTrue(
            blurHits.any { "Blur: 24 dp".lowercase().startsWith(it.title.lowercase()) },
            "Expected a glass blur hit matching the 'Blur: ... dp' slider via startsWith",
        )
        assertTrue(
            blurHits.any { "Blur the background".lowercase().startsWith(it.title.lowercase()) },
            "Expected a glass blur hit matching desktop 'Blur the background' switch via startsWith",
        )

        val matchedCategories = searchCategories("glass")
        assertTrue(
            matchedCategories.any { it.id == "style" && it.title == "Appearance" },
            "Searching categories for 'glass' should find Appearance ('style')",
        )
    }

    @Test
    fun allSettingsRoutesAreUniqueAndResolvable() {
        val ids = SettingsRoute.entries.map { it.id }
        assertEquals(ids.size, ids.distinct().size, "SettingsRoute IDs must be unique")

        for (route in SettingsRoute.entries) {
            assertEquals(route, SettingsRoute.fromId(route.id))
        }
        assertNull(SettingsRoute.fromId("nonexistent_settings_page"))
        assertNull(resolveSettingsTitle(null))

        // Every route except optional legacy alias `nav` (unless added to `subTitles`) must resolve a title.
        val unlabelled = SettingsRoute.entries.filter { resolveSettingsTitle(it.id).isNullOrBlank() }
        assertTrue(
            unlabelled.all { it == SettingsRoute.Nav },
            "Unexpected SettingsRoute entries without a resolved title: $unlabelled",
        )
    }

    @Test
    fun searchFindsTelegramSync() {
        for (query in listOf("telegram sync", "passcode", "sync channel")) {
            assertTrue(searchHits(query).any { it.page == "tgsync" }, "Expected the Telegram sync page for '$query'")
        }
        assertEquals(SettingsRoute.TgSync, SettingsRoute.fromId("tgsync"))
        assertEquals("Telegram sync", resolveSettingsTitle("tgsync"))
    }
}
