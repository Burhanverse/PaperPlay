package io.max.paperplay.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.vibrancy
import io.max.paperplay.ui.theme.LocalModernTokens
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }
enum class NavLayout(val label: String, val hint: String) {
    Pill("Pill", "The selected item expands to show its name."),
    Icons("Icons", "Icons only."),
    Labels("Labels", "Each icon has its name under it."),
    Dock("Dock", "Like Labels, but the bar spans the whole width."),
}
enum class SelectionLook(val label: String) { Fill("Fill"), Ring("Ring"), Soft("Soft"), Dot("Dot"), Text("Text") }
enum class IconSet(val label: String) {
    MaterialExpressive("Material 3 Expressive"),
    Tabler("Tabler"),
}
enum class ProgressBarStyle(val label: String) {
    SQUIGGLY_WAVE("Squiggly Wave"),
    AURORA_WAVE("Aurora Wave"),
}
enum class UiStyle(val label: String) {
    Default("Default"),
    Modern("Modern"),
}

enum class PlayerStyle(val label: String) {
    FollowApp("Follow app"),
    Default("Default"),
    Modern("Modern"),
}

internal fun parseUiStyle(raw: String?): UiStyle =
    if (raw.equals("modern", ignoreCase = true)) UiStyle.Modern else UiStyle.Default

internal fun parsePlayerStyle(raw: String?): PlayerStyle = when {
    raw.isNullOrBlank() -> PlayerStyle.FollowApp
    raw.equals("modern", ignoreCase = true) -> PlayerStyle.Modern
    raw.equals("default", ignoreCase = true) -> PlayerStyle.Default
    raw.equals("followapp", ignoreCase = true) || raw.equals("follow_app", ignoreCase = true) -> PlayerStyle.FollowApp
    else -> PlayerStyle.Default
}
enum class LyricsTextSize(val label: String, val scale: Float) {
    Small("Small", 0.85f),
    Medium("Medium", 1.0f),
    Large("Large", 1.2f),
}
enum class LookGroup(val label: String, val hint: String) {
    Nav("Navigation bar", "The bottom bar, or the sidebar on desktop"),
    MiniPlayer("Mini player", "The song bar above the navigation bar on a phone"),
    Bars("Top bars", "App bars at the top of pages"),
    Cards("Cards", "Cards and tiles"),
    Overlays("Dialogs, sheets and menus", "Anything that opens over a page"),
    Player("Player bar", "The bar along the bottom of a desktop window"),
}
enum class Look { Material, Glass }

/** The modern full-screen player's background: the blurred cover (backdrop blur applies), the cover's colours, plain, or the app's own. */
enum class PlayerBg(val label: String) { Cover("Cover"), Colours("Cover colours"), Plain("Plain"), App("Same as app") }
/** How the modern player's buttons are drawn: a solid tile, frosted glass over the backdrop, an outline, or the icon alone. */
enum class PlayerButtonStyle(val label: String) { Solid("Solid"), Glass("Glass"), Outline("Outline"), Clear("Icon only") }
/** The modern player's icon colour: plain white, the cover's colour, or a gradient of the cover's two main colours. */
/** Where the player's button backgrounds take their colour from. Cover is the default. */
enum class PlayerButtonColour(val label: String) { Cover("Cover"), Wallpaper("Wallpaper"), Plain("Plain") }

enum class PlayerIconStyle(val label: String) { Plain("Plain"), Themed("Cover colour"), Gradient("Gradient"), Wallpaper("Wallpaper") }
enum class PlayerButtonGroup(val label: String) {
    LyricsFavorite("Lyrics and favourite"), ShuffleRepeat("Shuffle and repeat"), Equalizer("Equalizer"), QueuePlaylist("Queue and add to playlist"),
}

/** Parts whose corners have their own size. The sidebar and the player bar already have theirs. */
enum class CornerArea(val label: String, val hint: String) {
    Panels("Page panels", "The big cards on desktop: the page and the playing panel"),
    Cards("Cards and rows", "Tiles, list rows and settings cards"),
    Covers("Covers", "Album and playlist art everywhere"),
    Chips("Chips and tags", "Format tags, filter chips and the search field"),
    Dialogs("Dialogs and menus", "Anything that opens over a page"),
    Bars("Bottom bars", "The navigation bar and the mini player"),
}

class AccentOption(val id: String, val label: String, val color: Int)

val accentOptions = listOf(
    AccentOption("violet", "Violet", 0xFF7C5CFF.toInt()),
    AccentOption("ocean", "Ocean", 0xFF2F80ED.toInt()),
    AccentOption("mint", "Mint", 0xFF2FBF8F.toInt()),
    AccentOption("amber", "Amber", 0xFFE8A33D.toInt()),
    AccentOption("coral", "Coral", 0xFFF2643D.toInt()),
    AccentOption("rose", "Rose", 0xFFE8487F.toInt()),
    AccentOption("slate", "Slate", 0xFF7B8CA8.toInt()),
)

/** Look and layout choices, stored under the same pref keys as the Flutter app so a restored backup carries over. */
class UiPrefs(private val read: (String) -> String?, private val write: (String, String) -> Unit) {
    /** A saved text value by key, for small per-screen choices such as one playlist's sort order. */
    fun getString(key: String): String? = read(key)
    fun putString(key: String, value: String) = write(key, value)
    /** How song lists are ordered, shared by every list and kept between launches. */
    var songSort by mutableStateOf(io.max.paperplay.ui.logic.SongSort.entries.firstOrNull { it.name == read("song_sort") } ?: io.max.paperplay.ui.logic.SongSort.Added)
        private set
    var songSortReverse by mutableStateOf(read("song_sort_rev") == "true")
        private set

    fun setSongSort(sort: io.max.paperplay.ui.logic.SongSort, reverse: Boolean) {
        songSort = sort; songSortReverse = reverse
        write("song_sort", sort.name); write("song_sort_rev", "$reverse")
    }

    var themeMode by mutableStateOf(ThemeMode.entries.firstOrNull { it.name.lowercase() == read("theme_mode") } ?: ThemeMode.System)
        private set
    var amoled by mutableStateOf(read("theme_amoled") != "false")
        private set
    /** "dynamic", "cover" or an accent id. */
    var accent by mutableStateOf(read("theme_accent") ?: "dynamic")
        private set
    var floatingNav by mutableStateOf(read("floating_nav") != "false")
        private set
    /** The page background. Older installs only stored cover_gradient: absent or "true" is Cover, "false" is Plain. */
    var background by mutableStateOf(
        BgMode.entries.firstOrNull { it.name.lowercase() == read("bg_mode") } ?: if (read("cover_gradient") == "false") BgMode.Plain else BgMode.Cover
    )
        private set
    val coverGradient: Boolean get() = background == BgMode.Cover || background == BgMode.CoverBlur
    /** Standby mode settings (standby_* keys). */
    val standby = StandbyPrefs(read, write)
    private fun int(key: String, def: Int) = read(key)?.toIntOrNull() ?: def
    private fun flt(key: String, def: Float) = read(key)?.toFloatOrNull() ?: def
    var bgGradC1 by mutableStateOf(int("bg_grad_c1", 0xFF7C5CFF.toInt()))
        private set
    var bgGradC2 by mutableStateOf(int("bg_grad_c2", 0xFF101820.toInt()))
        private set
    /** Third gradient stop as ARGB; 0 means none. */
    var bgGradC3 by mutableStateOf(int("bg_grad_c3", 0))
        private set
    var bgGradAngle by mutableStateOf(flt("bg_grad_angle", 90f))
        private set
    var bgGradCover by mutableStateOf(read("bg_grad_cover") == "true")
        private set
    var bgImage by mutableStateOf(read("bg_image")?.takeIf { it.isNotEmpty() })
        private set
    var bgBlur by mutableStateOf(flt("bg_blur", 16f))
        private set
    var bgDim by mutableStateOf(flt("bg_dim", 0.35f))
        private set
    /** The Cover background's picture: blur in dp and how much it is dimmed (0..0.85). Starts from the player's backdrop blur, which it used before. */
    var coverBgBlur by mutableStateOf(flt("cover_bg_blur", flt("modern_player_blur", 24f)).coerceIn(0f, 40f))
    fun putCoverBgBlur(v: Float) { coverBgBlur = v.coerceIn(0f, 40f); write("cover_bg_blur", "$coverBgBlur") }
    var coverBgDim by mutableStateOf(flt("cover_bg_dim", 0.2f).coerceIn(0f, 0.85f))
    fun putCoverBgDim(v: Float) { coverBgDim = v.coerceIn(0f, 0.85f); write("cover_bg_dim", "$coverBgDim") }
    var bgAnim by mutableStateOf(BgAnim.entries.firstOrNull { it.name.lowercase() == read("bg_anim") } ?: BgAnim.Stars)
        private set
    var bgAnimC1 by mutableStateOf(int("bg_anim_c1", 0xFFFFFFFF.toInt()))
        private set
    var bgAnimC2 by mutableStateOf(int("bg_anim_c2", 0xFF0B1026.toInt()))
        private set
    var bgAnimSpeed by mutableStateOf(flt("bg_anim_speed", 1f))
        private set
    var bgAnimDensity by mutableStateOf(flt("bg_anim_density", 0.5f))
        private set
    /** True at start when the last queue will be put back, so the desktop can keep room for the now playing panel from the first frame. */
    val songExpected: Boolean = read("restore_session") != "false" && !read("session_queue").isNullOrEmpty()
    var nowPlayingPanel by mutableStateOf(read("now_playing_panel") != "false")
        private set
    /** Transitions become instant (see [io.max.paperplay.ui.theme.LocalReduceMotion]). */
    var reduceMotion by mutableStateOf(read("reduce_motion") == "true")
    /** The tiles and cards flying in when Home first appears. On unless turned off. */
    var homeAnimation by mutableStateOf(read("home_animation") != "false")
        private set
    var profileName by mutableStateOf(read("profile_name") ?: "Listener")
        private set
    var profilePhoto by mutableStateOf(read("profile_photo")?.takeIf { it.isNotEmpty() })
        private set
    var iconSet by mutableStateOf(IconSet.entries.firstOrNull { it.name.lowercase() == read("icon_set") } ?: IconSet.MaterialExpressive)
        private set
    var progressBarStyle by mutableStateOf(
        ProgressBarStyle.entries.firstOrNull { it.name.equals(read("progress_bar_style"), ignoreCase = true) } ?: ProgressBarStyle.SQUIGGLY_WAVE
    )
        private set
    var uiStyle by mutableStateOf(parseUiStyle(read("ui_style")))
        private set
    var playerStyle by mutableStateOf(parsePlayerStyle(read("player_style")))
        private set
    var modernPlayerBlur by mutableStateOf(flt("modern_player_blur", 24f).coerceIn(0f, 40f))
        private set
    var lyricsTextSize by mutableStateOf(
        LyricsTextSize.entries.firstOrNull { it.name.equals(read("lyrics_text_size"), ignoreCase = true) } ?: LyricsTextSize.Medium
    )
        private set
    var lyricsSecondary by mutableStateOf(read("lyrics_secondary") != "false")
        private set
    var lyricsSecondaryKind by mutableStateOf(
        read("lyrics_secondary_kind")?.takeIf { it == "romanized" || it == "translation" } ?: "romanized"
    )
        private set

    private val nav0 = runCatching { Json.parseToJsonElement(read("nav_style").orEmpty()).jsonObject }.getOrNull()
    var navLayout by mutableStateOf(NavLayout.entries.firstOrNull { it.name.lowercase() == nav0?.str("layout") } ?: NavLayout.Pill)
        private set
    var barRadius by mutableStateOf(nav0?.num("barRadius") ?: 100f)
        private set
    var selectionRadius by mutableStateOf(nav0?.num("selectionRadius") ?: 100f)
        private set
    var selectionLook by mutableStateOf(SelectionLook.entries.firstOrNull { it.name.lowercase() == nav0?.str("look") } ?: SelectionLook.Fill)
        private set

    var cornerRadius by mutableStateOf(read("nav_radius")?.toFloatOrNull() ?: nav0?.num("barRadius") ?: 100f)
        private set

    /** Desktop sidebar width in dp when expanded. */
    var sidebarWidth by mutableStateOf(read("sidebar_width")?.toFloatOrNull()?.coerceIn(180f, 320f) ?: 240f)
        private set
    fun putSidebarWidth(v: Float) { sidebarWidth = v; write("sidebar_width", "$v") }

    /** Desktop glass can blur the page behind each part, which is heavy; off keeps the tint and rim only. */
    var desktopBlur by mutableStateOf(read("glass_desktop_blur") == "true")
        private set
    fun putDesktopBlur(v: Boolean) { desktopBlur = v; write("glass_desktop_blur", "$v") }

    /** Desktop player bar: corner size (0..100), a solid card behind it when the look is Material, and hidden buttons. */
    var playerRadius by mutableStateOf(read("player_radius")?.toFloatOrNull()?.coerceIn(0f, 100f) ?: 40f)
        private set
    fun putPlayerRadius(v: Float) { playerRadius = v; write("player_radius", "$v") }
    /** Format badge (FLAC, Hi-Res, Dolby) on the desktop mini player. */
    /** The desktop player bar's seek bar takes its colours from the cover. */
    var themedSeek by mutableStateOf(read("themed_seek") != "false")
    fun putThemedSeek(v: Boolean) { themedSeek = v; write("themed_seek", "$v") }
    /** Modern full-screen player: its own background and buttons. Every default is the look it had before these existed. */
    var playerBg by mutableStateOf(PlayerBg.entries.firstOrNull { it.name == read("player_bg") } ?: PlayerBg.Cover)
    fun putPlayerBg(v: PlayerBg) { playerBg = v; write("player_bg", v.name) }
    var playerButtons by mutableStateOf(PlayerButtonStyle.entries.firstOrNull { it.name == read("player_buttons") }?.takeIf { it != PlayerButtonStyle.Glass } ?: PlayerButtonStyle.Solid)
    fun putPlayerButtons(v: PlayerButtonStyle) { playerButtons = v; write("player_buttons", v.name) }
    /** Corner size of the player's buttons in percent of their height (0 square, 50 round); below 0 they follow the app's corners. */
    var playerButtonCorners by mutableStateOf(read("player_button_corners")?.toFloatOrNull() ?: -1f)
    fun putPlayerButtonCorners(v: Float) { playerButtonCorners = v; write("player_button_corners", "$v") }
    var playerIcons by mutableStateOf(PlayerIconStyle.entries.firstOrNull { it.name == read("player_icons") } ?: PlayerIconStyle.Plain)
    fun putPlayerIcons(v: PlayerIconStyle) { playerIcons = v; write("player_icons", v.name) }
    var playerButtonColour by mutableStateOf(PlayerButtonColour.entries.firstOrNull { it.name == read("player_button_colour") } ?: PlayerButtonColour.Cover)
    fun putPlayerButtonColour(v: PlayerButtonColour) { playerButtonColour = v; write("player_button_colour", v.name) }
    var playerAccentPlay by mutableStateOf(read("player_accent_play") == "true")
    fun putPlayerAccentPlay(v: Boolean) { playerAccentPlay = v; write("player_accent_play", "$v") }
    /** Which button groups the modern player shows; all on by default. */
    var playerShows by mutableStateOf(PlayerButtonGroup.entries.filter { read("player_show_${it.name.lowercase()}") != "false" }.toSet())
    fun putPlayerShows(g: PlayerButtonGroup, on: Boolean) { playerShows = if (on) playerShows + g else playerShows - g; write("player_show_${g.name.lowercase()}", "$on") }
    /**
     * The colours come from the playing song (Appearance > Colours > The song). The navigation bar and mini player then take the cover's tint too,
     * so the whole app matches; with the wallpaper or one colour they stay in that colour like the cards. The PC has no wallpaper colour.
     */
    val coloursFromSong: Boolean get() = accent == "cover" || (accent == "dynamic" && !io.max.paperplay.ui.isPhone)
    /** Playlists hidden from Home by a long press; they stay everywhere else (Library, search, the playlist's own menu brings them back). */
    var homeHidden by mutableStateOf(read("home_hidden").orEmpty().split(',').filter { it.isNotEmpty() }.toSet())
    fun putHomeHidden(id: String, hidden: Boolean) { homeHidden = if (hidden) homeHidden + id else homeHidden - id; write("home_hidden", homeHidden.joinToString(",")) }
    /** Aurora Wave rises and drifts with the music (the same sound reading as Standby). */
    var auroraMusic by mutableStateOf(read("aurora_music") == "true")
    fun putAuroraMusic(v: Boolean) { auroraMusic = v; write("aurora_music", "$v") }
    var miniFormat by mutableStateOf(read("mini_format") != "false")
    fun putMiniFormat(v: Boolean) { miniFormat = v; write("mini_format", "$v") }
    var playerCard by mutableStateOf(read("player_card") == "true")
        private set
    fun putPlayerCard(v: Boolean) { playerCard = v; write("player_card", "$v") }
    private var playerHidden by mutableStateOf(read("player_hidden").orEmpty().split(',').filter { it.isNotBlank() }.toSet())
    fun playerButton(id: String): Boolean = id !in playerHidden
    fun setPlayerButton(id: String, on: Boolean) {
        playerHidden = if (on) playerHidden - id else playerHidden + id
        write("player_hidden", playerHidden.joinToString(","))
    }

    val cornerScale: Float get() = (cornerRadius / 100f).coerceIn(0f, 1f)

    /** Corner size per area, 0..100. An area never set follows the old single corner setting. */
    private val radii = mutableStateMapOf<CornerArea, Float>().also { m ->
        for (a in CornerArea.entries) read("radius_${a.name.lowercase()}")?.toFloatOrNull()?.let { m[a] = it.coerceIn(0f, 100f) }
    }
    // Bottom bars used the card corners before they had their own, so they start from those.
    fun radius(a: CornerArea): Float = radii[a] ?: if (a == CornerArea.Bars) radii[CornerArea.Cards] ?: cornerRadius else cornerRadius
    fun cornerScale(a: CornerArea): Float = (radius(a) / 100f).coerceIn(0f, 1f)
    fun putRadius(a: CornerArea, v: Float) { radii[a] = v; write("radius_${a.name.lowercase()}", "$v") }

    private val glass0 = runCatching { Json.parseToJsonElement(read("glass_style").orEmpty()).jsonObject }.getOrNull()
    var glass by mutableStateOf(GlassStyle().let { d ->
        fun bool(k: String, def: Boolean) = (glass0?.get(k) as? JsonPrimitive)?.booleanOrNull ?: def
        GlassStyle(
            blur = glass0?.num("blur") ?: d.blur, lensHeight = glass0?.num("lensHeight") ?: d.lensHeight,
            lensAmount = glass0?.num("lensAmount") ?: d.lensAmount, depth = bool("depth", d.depth), chromatic = bool("chromatic", d.chromatic),
            saturation = glass0?.num("saturation") ?: d.saturation, tint = glass0?.num("tint") ?: d.tint,
            edgeWidth = glass0?.num("edgeWidth") ?: d.edgeWidth, edgeAlpha = glass0?.num("edgeAlpha") ?: d.edgeAlpha,
            edgeStyle = glass0?.num("edgeStyle")?.toInt() ?: d.edgeStyle, shadowRadius = glass0?.num("shadowRadius") ?: d.shadowRadius,
            shadowAlpha = glass0?.num("shadowAlpha") ?: d.shadowAlpha, innerRadius = glass0?.num("innerRadius") ?: d.innerRadius,
            innerAlpha = glass0?.num("innerAlpha") ?: d.innerAlpha,
        )
    })
        private set
    val glassBlur: Float get() = glass.blur
    val glassTint: Float get() = glass.tint

    val looks = mutableStateMapOf<LookGroup, Look>().apply {
        for (g in LookGroup.entries) {
            val saved = read("look_${g.name.lowercase()}")
            // The mini player had no choice of its own before: until one is saved it keeps what the navigation bar has.
            put(g, Look.entries.firstOrNull { it.name.lowercase() == saved } ?: when (g) {
                LookGroup.Nav -> Look.Glass
                LookGroup.MiniPlayer -> get(LookGroup.Nav) ?: Look.Glass
                else -> Look.Material
            })
        }
    }

    fun look(g: LookGroup): Look = looks[g] ?: Look.Material

    fun flag(key: String, default: Boolean): Boolean = read(key)?.let { it == "true" } ?: default
    fun putProfileName(name: String) { profileName = name; write("profile_name", name) }
    fun putProfilePhoto(path: String?) { profilePhoto = path; write("profile_photo", path.orEmpty()) }
    fun putIconSet(set: IconSet) { iconSet = set; write("icon_set", set.name.lowercase()) }
    fun putProgressBarStyle(style: ProgressBarStyle) { progressBarStyle = style; write("progress_bar_style", style.name.lowercase()) }
    fun putUiStyle(style: UiStyle) { uiStyle = style; write("ui_style", style.name.lowercase()) }
    fun putPlayerStyle(style: PlayerStyle) { playerStyle = style; write("player_style", style.name.lowercase()) }
    fun putModernPlayerBlur(blur: Float) { val c = blur.coerceIn(0f, 40f); modernPlayerBlur = c; write("modern_player_blur", "$c") }
    /** How much the cover behind the player is darkened, like the app background's Dim. */
    var modernPlayerDim by mutableStateOf(flt("modern_player_dim", 0f).coerceIn(0f, 0.85f))
    fun putModernPlayerDim(v: Float) { modernPlayerDim = v.coerceIn(0f, 0.85f); write("modern_player_dim", "$modernPlayerDim") }
    fun putLyricsTextSize(size: LyricsTextSize) { lyricsTextSize = size; write("lyrics_text_size", size.name.lowercase()) }
    fun putLyricsSecondary(on: Boolean) { lyricsSecondary = on; write("lyrics_secondary", "$on") }
    fun putLyricsSecondaryKind(kind: String) { lyricsSecondaryKind = kind; write("lyrics_secondary_kind", kind) }
    fun putThemeMode(m: ThemeMode) { themeMode = m; write("theme_mode", m.name.lowercase()) }
    fun putAmoled(on: Boolean) { amoled = on; write("theme_amoled", "$on") }
    fun putAccent(id: String) { accent = id; write("theme_accent", id) }
    fun putFloatingNav(on: Boolean) { floatingNav = on; write("floating_nav", "$on") }
    fun putCoverGradient(on: Boolean) = putBackground(if (on) BgMode.Cover else BgMode.Plain)
    fun putBackground(m: BgMode) { background = m; write("bg_mode", m.name.lowercase()); write("cover_gradient", "${m != BgMode.Plain}") }
    fun putBgGrad(c1: Int = bgGradC1, c2: Int = bgGradC2, c3: Int = bgGradC3, angle: Float = bgGradAngle, cover: Boolean = bgGradCover) {
        bgGradC1 = c1; bgGradC2 = c2; bgGradC3 = c3; bgGradAngle = angle; bgGradCover = cover
        write("bg_grad_c1", "$c1"); write("bg_grad_c2", "$c2"); write("bg_grad_c3", "$c3"); write("bg_grad_angle", "$angle"); write("bg_grad_cover", "$cover")
    }
    fun putBgImage(path: String?, blur: Float = bgBlur, dim: Float = bgDim) {
        bgImage = path; bgBlur = blur; bgDim = dim
        write("bg_image", path.orEmpty()); write("bg_blur", "$blur"); write("bg_dim", "$dim")
    }
    fun putBgAnim(anim: BgAnim = bgAnim, c1: Int = bgAnimC1, c2: Int = bgAnimC2, speed: Float = bgAnimSpeed, density: Float = bgAnimDensity) {
        bgAnim = anim; bgAnimC1 = c1; bgAnimC2 = c2; bgAnimSpeed = speed; bgAnimDensity = density
        write("bg_anim", anim.name.lowercase()); write("bg_anim_c1", "$c1"); write("bg_anim_c2", "$c2")
        write("bg_anim_speed", "$speed"); write("bg_anim_density", "$density")
    }
    fun putNowPlayingPanel(on: Boolean) { nowPlayingPanel = on; write("now_playing_panel", "$on") }
    fun putReduceMotion(on: Boolean) { reduceMotion = on; write("reduce_motion", "$on") }
    fun putHomeAnimation(on: Boolean) { homeAnimation = on; write("home_animation", "$on") }
    fun setLook(g: LookGroup, l: Look) { looks[g] = l; write("look_${g.name.lowercase()}", l.name.lowercase()) }

    /** One value for every area, the sidebar and the player bar. */
    fun putCornerRadius(value: Float) {
        cornerRadius = value
        write("nav_radius", "$value")
        for (a in CornerArea.entries) putRadius(a, value)
        putPlayerRadius(value)
        setNav(bar = value, selection = value)
    }

    fun setNav(layout: NavLayout = navLayout, bar: Float = barRadius, selection: Float = selectionRadius, look: SelectionLook = selectionLook) {
        navLayout = layout; barRadius = bar; selectionRadius = selection; selectionLook = look
        write("nav_style", buildJsonObject {
            put("layout", layout.name.lowercase()); put("barRadius", bar.toDouble())
            put("selectionRadius", selection.toDouble()); put("look", look.name.lowercase())
        }.toString())
    }

    fun updateGlass(g: GlassStyle) {
        glass = g
        // Keeps the other glass fields a restored backup may hold.
        val old = runCatching { Json.parseToJsonElement(read("glass_style").orEmpty()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        fun n(v: Float) = JsonPrimitive(v.toDouble())
        write("glass_style", JsonObject(old + mapOf(
            "blur" to n(g.blur), "lensHeight" to n(g.lensHeight), "lensAmount" to n(g.lensAmount),
            "depth" to JsonPrimitive(g.depth), "chromatic" to JsonPrimitive(g.chromatic),
            "saturation" to n(g.saturation), "tint" to n(g.tint), "edgeWidth" to n(g.edgeWidth), "edgeAlpha" to n(g.edgeAlpha),
            "edgeStyle" to JsonPrimitive(g.edgeStyle), "shadowRadius" to n(g.shadowRadius), "shadowAlpha" to n(g.shadowAlpha),
            "innerRadius" to n(g.innerRadius), "innerAlpha" to n(g.innerAlpha),
        )).toString())
    }

    /** The accent as ARGB, or null for dynamic and cover colours. */
    val seed: Int? get() = accentOptions.firstOrNull { it.id == accent }?.color
}

/** Liquid glass material. Distances in dp. edgeStyle: 0 directional, 1 ambient, 2 plain. */
data class GlassStyle(
    val blur: Float = 8f,
    val lensHeight: Float = 12f,
    val lensAmount: Float = 24f,
    val depth: Boolean = false,
    val chromatic: Boolean = false,
    val saturation: Float = 1.5f,
    val tint: Float = 0.35f,
    val edgeWidth: Float = 1f,
    val edgeAlpha: Float = 1f,
    val edgeStyle: Int = 0,
    val shadowRadius: Float = 16f,
    val shadowAlpha: Float = 0.12f,
    val innerRadius: Float = 16f,
    val innerAlpha: Float = 0f,
)

private fun JsonObject.str(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

private fun JsonObject.num(key: String): Float? = (get(key) as? JsonPrimitive)?.doubleOrNull?.toFloat()

val LocalUiPrefs = staticCompositionLocalOf<UiPrefs?> { null }

/** True when [group] is set to the glass look. */
@Composable
fun glassLook(group: LookGroup): Boolean = LocalUiPrefs.current?.look(group) == Look.Glass

/** The one corner size of every card, before the Shapes setting scales it. */
val CARD_CORNER = 24.dp

/** The corner shape of every part that follows the corner settings, scaled by its slider. */
@Composable
fun appShape(base: Dp, area: CornerArea = CornerArea.Cards): androidx.compose.foundation.shape.CornerBasedShape {
    val scale = LocalUiPrefs.current?.cornerScale(area) ?: 1f
    // Every card has the same corners (24 dp times the Shapes setting): cards drawn with 16 to 34 dp next to each other looked mismatched.
    @Suppress("NAME_SHADOWING") val base = if (area == CornerArea.Cards) CARD_CORNER else base
    // Plain rounded corners, not the smooth "squircle" path: Android clips a custom path on every frame for every card, cover and chip,
    // which took about 5 ms of each 8 ms frame at 120 Hz (measured 29 Nov: 7.3 ms -> 2.6 ms of drawing per frame on the owner's phone).
    return remember(base, scale) { androidx.compose.foundation.shape.RoundedCornerShape(base * scale) }
}

/** The corner radius [appShape] draws for [base] in [area], the Shapes slider included. */
@Composable
fun cornerRadius(base: Dp, area: CornerArea = CornerArea.Cards): Dp =
    (if (area == CornerArea.Cards) CARD_CORNER else base) * (LocalUiPrefs.current?.cornerScale(area) ?: 1f)

/**
 * Concentric corners: a part inset by [padding] in a shape whose corners are [outer] curves around the same centre when its own
 * corners are [outer] minus [padding]. Never under 4 dp: when the padding is as large as the corner, a square corner in a round one
 * looks wrong. The other way round, a shape around a part (a press area around a cover) is the part's radius plus the padding.
 * Only for equal padding at the corner: with different side and top padding no single centre exists.
 */
fun concentric(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(4.dp)

private val rimColor = Color.White.copy(alpha = 0.18f)

/**
 * A card, bar or overlay surface. Glass: the page background layer blurred behind a tint (real blur where a layer
 * and Android 12+ or desktop exist), else a tint with enough opacity to keep text readable. Material: solid tonal colour.
 * Every setting on the Glass page applies: blur and tint, colour saturation, the edge line (width, brightness, reflection),
 * the outer shadow and the inner glow. Without a blur layer the surface is the tint with the same edge, shadow and glow.
 */
@Composable
fun Modifier.partSurface(group: LookGroup, color: Color, shape: Shape, plain: Boolean = false): Modifier {
    val prefs = LocalUiPrefs.current
    if (prefs == null || prefs.look(group) != Look.Glass) return clip(shape).background(color)
    return glassSurface(prefs, color, shape, io.max.paperplay.ui.LocalGlassBackdrop.current, plain)
}

/** The glass material itself, over [backdrop]; shared by every glass part and the preview on the Glass page, so the preview shows exactly what parts get. */
@Composable
fun Modifier.glassSurface(prefs: UiPrefs, color: Color, shape: Shape, backdrop: com.kyant.backdrop.Backdrop?, plain: Boolean = false): Modifier {
    val reduced = io.max.paperplay.ui.theme.LocalReducedTransparency.current
    // Plain: the blurred material only, no edge line, shadow or glow (for a strip inside a glass card, such as a pinned list bar).
    val modern = plain || io.max.paperplay.ui.theme.LocalModernTokens.current.enabled
    val alpha = surfaceAlpha(prefs.glassTint)
    val blurDp = prefs.glassBlur.dp
    val g = prefs.glass
    return if (backdrop != null && !reduced && (io.max.paperplay.ui.isPhone || prefs.desktopBlur)) {
        val edge = when (g.edgeStyle) { 1 -> com.kyant.backdrop.highlight.Highlight.Ambient; 2 -> com.kyant.backdrop.highlight.Highlight.Plain; else -> com.kyant.backdrop.highlight.Highlight.Default }
        clip(shape)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = { if (g.saturation != 1f) colorControls(saturation = g.saturation) else vibrancy(); blur(blurDp.toPx()) },
                highlight = if (!modern && g.edgeWidth > 0f) ({ edge.copy(width = g.edgeWidth.dp, blurRadius = (g.edgeWidth / 2f).dp, alpha = g.edgeAlpha) }) else null,
                shadow = if (!modern && g.shadowRadius > 0f && g.shadowAlpha > 0f) ({ com.kyant.backdrop.shadow.Shadow(radius = g.shadowRadius.dp, color = Color.Black.copy(alpha = g.shadowAlpha)) }) else null,
                innerShadow = if (!modern && g.innerAlpha > 0f) ({ com.kyant.backdrop.shadow.InnerShadow(radius = g.innerRadius.dp, color = Color.White.copy(alpha = g.innerAlpha)) }) else null,
                onDrawSurface = { drawRect(color.copy(alpha = alpha)) },
            )
    } else if (plain) {
        // Without the blur a see-through strip would show the rows under it, so it stays solid.
        clip(shape).background(color)
    } else {
        val white = Color.White
        val edgeBrush: Brush = when (g.edgeStyle) {
            0 -> Brush.linearGradient(listOf(white.copy(alpha = g.edgeAlpha * 0.9f), white.copy(alpha = g.edgeAlpha * 0.08f), white.copy(alpha = g.edgeAlpha * 0.45f)))
            1 -> androidx.compose.ui.graphics.SolidColor(white.copy(alpha = g.edgeAlpha * 0.4f))
            else -> androidx.compose.ui.graphics.SolidColor(white.copy(alpha = g.edgeAlpha * 0.6f))
        }
        val fill = color.copy(alpha = if (reduced) 0.92f else maxOf(alpha, 0.6f))
        val shadowMod = when {
            modern -> this
            g.shadowRadius > 0f && g.shadowAlpha > 0f -> shadow((g.shadowRadius / 2f).dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = g.shadowAlpha), spotColor = Color.Black.copy(alpha = g.shadowAlpha))
            else -> this
        }
        shadowMod
            .clip(shape)
            .background(fill)
            // The inner glow: a soft light along the top edge, g.innerRadius deep.
            .drawBehind {
                if (!modern && g.innerAlpha > 0f && g.innerRadius > 0f) drawRect(Brush.verticalGradient(listOf(white.copy(alpha = g.innerAlpha), Color.Transparent), endY = g.innerRadius.dp.toPx()))
            }
            .then(if (!modern && g.edgeWidth > 0f) Modifier.border(g.edgeWidth.dp, edgeBrush, shape) else Modifier)
    }
}

internal fun surfaceAlpha(tint: Float): Float = 0.25f + tint.coerceIn(0f, 1f) * 0.7f

/** Dialog and menu colour for the Overlays part. Dialogs live in their own window, so they use the tint without a blur layer. */
@Composable
fun overlayColor(base: Color = MaterialTheme.colorScheme.surfaceContainerHigh): Color {
    val prefs = LocalUiPrefs.current
    if (prefs == null || prefs.look(LookGroup.Overlays) != Look.Glass) return base
    // Menus are separate windows, so they cannot blur the page behind them; they stay nearly solid so the text behind never shows through.
    return base.copy(alpha = maxOf(surfaceAlpha(prefs.glassTint), 0.95f))
}

/** The light rim of a glass overlay; nothing for Material or Modern (borderless). */
@Composable
fun overlayRim(shape: Shape): Modifier =
    if (!io.max.paperplay.ui.theme.LocalModernTokens.current.enabled && glassLook(LookGroup.Overlays)) {
        Modifier.border(1.dp, rimColor, shape)
    } else {
        Modifier
    }

