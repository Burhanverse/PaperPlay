package io.max.paperplay.core.metadata

/*
 * Display names for albums and artists. The tags in the library are never changed: these only decide what the Albums and
 * Artists pages show, how they group and how they sort. Real names that use symbols ($uicideboy$, *NSYNC, (G)I-DLE, !!!,
 * ...Baby One More Time) are kept; only junk that uploaders and tag tools add is taken off.
 */

private val voiceCredit = Regex("\\s*[(（\\[]\\s*(?:CV|C\\.V\\.|VO|Voice)\\s*[:：.]?[^)）\\]]*[)）\\]]?", RegexOption.IGNORE_CASE)
private val topicSuffix = Regex("\\s+-\\s+Topic$", RegexOption.IGNORE_CASE)
private val releaseSuffix = Regex("\\s+-\\s+(?:Single|EP)$", RegexOption.IGNORE_CASE)
private val qualityTag = Regex("\\s*[\\[(](?:flac|mp3|m4a|aac|wav|alac|hi-?res|lossless|\\d+\\s*kbps|explicit|clean|\\d{4})[\\])]", RegexOption.IGNORE_CASE)
/** "(Original Motion Picture Soundtrack)", "[OST]", " - Original Score" and the like: the same album as the bare film name. */
private val soundtrackTag = Regex(
    "\\s*[(\\[][^)\\]]*\\b(?:sound\\s?track|ost|score)\\b[^)\\]]*[)\\]]" +
        "|\\s+-\\s+(?:original\\s+)?(?:motion\\s+picture\\s+)?(?:sound\\s?track|score)\\b.*$",
    RegexOption.IGNORE_CASE,
)
/**
 * Edition labels, the same album with more songs or a new master: "(Deluxe Edition)", "(Digital Deluxe)", "(Re-Pack)",
 * "(10th Anniversary Deluxe Edition)", "(Remastered 2011)", "(Bonus Edition)", " - Japan Tour Edition", "(Video Version)",
 * a "(feat. X)" on a single's album and a "(From "Film")" on a film song's album.
 * Not "(Remixes)", "(Acoustic)", "(Instrumental)", "(Live ...)" or "(Taylor's Version)": those are different music.
 */
private val editionTag = Regex(
    "\\s*[(\\[](?:[^)\\]]*\\b(?:deluxe|expanded|special|extended|collector'?s|anniversary|bonus\\s+tracks?|re-?pack|remaster(?:ed)?|digital|edition)\\b[^)\\]]*" +
        "|(?:feat\\.?|ft\\.?|featuring)\\s[^)\\]]*|(?:lyric\\s+)?video\\s+version|from\\s[^)\\]]*)[)\\]]" +
        "|\\s+-\\s+(?:\\d{4}\\s+)?(?:deluxe|expanded|special|extended|anniversary|remaster(?:ed)?|\\w+(?:\\s+\\w+)?\\s+edition)\\b.*$",
    RegexOption.IGNORE_CASE,
)
private val spaces = Regex("\\s+")
private val letterOrDigit = Regex("[\\p{L}\\p{N}]")
private val quotes = "\"“”„«»「」『』"

/** Takes off a quote mark that has no partner (`"Aikatsu! Pripara` -> `Aikatsu! Pripara`), and quotes that wrap the whole name. */
private fun unquote(s: String): String {
    var t = s
    if (t.length >= 2 && t.first() in quotes && t.last() in quotes) t = t.substring(1, t.length - 1).trim()
    if (t.count { it in quotes } == 1) t = t.filterNot { it in quotes }.trim()
    return t
}

/** Takes off a dangling dash, comma or colon at either end ("- (Deluxe)" -> "(Deluxe)", "Title -" -> "Title"), never the whole name. */
private fun trimJoiners(s: String): String {
    val t = s.trim().trimStart('-', '–', '—', ',', ';', ':', '|', ' ').trimEnd('-', '–', '—', ',', ';', ':', '|', ' ')
    return if (letterOrDigit.containsMatchIn(t)) t else s.trim()
}

/** One artist's name as the app shows it: no `(CV: ...)` voice credit, no ` - Topic`, no stray quote marks or edge dashes. */
fun cleanArtistName(raw: String): String {
    var t = raw.replace(voiceCredit, "").replace(topicSuffix, "").replace(spaces, " ").trim()
    t = trimJoiners(unquote(t))
    return t.ifEmpty { raw.trim() }
}

/** An album's name as the app shows it: no ` - Single` / ` - EP`, no soundtrack label, no `(FLAC)`-style tags, no stray quote marks or edge dashes. */
fun cleanAlbumName(raw: String): String {
    var t = raw.replace(qualityTag, "").replace(soundtrackTag, "").replace(editionTag, "").replace(releaseSuffix, "").replace(spaces, " ").trim()
    t = trimJoiners(unquote(t))
    return t.ifEmpty { raw.trim() }
}

private val separators = listOf(",", "&", ";", " / ", " feat. ", " feat ", " ft. ", " ft ", " x ", " × ", " vs. ", " vs ")

/**
 * Each artist of a credit, cleaned, in order and without repeats. Splits on `,` `&` `;` ` / ` `feat.` `ft.` `x` `×` `vs`, but
 * never inside brackets, so `Laala Manaka (CV: Himika Akaneya), Mirei Minami` gives two names, not four pieces. "x" and "vs"
 * split only between two capitalised names (`Anirudh x Arijit Singh`). "and" and "with" never split: too many bands use them
 * (`Simon and Garfunkel`, `Florence and the Machine`).
 */
fun splitArtistsClean(credit: String): List<String> {
    val parts = ArrayList<String>()
    val buf = StringBuilder()
    var depth = 0
    var i = 0
    val lower = credit.lowercase()
    fun flush() { buf.toString().let { if (it.isNotBlank()) parts += it }; buf.setLength(0) }
    while (i < credit.length) {
        val c = credit[i]
        if (c in "([（【{") depth++
        if (c in ")]）】}" && depth > 0) depth--
        if (depth == 0) {
            val sep = separators.firstOrNull { lower.startsWith(it, i) }
            if (sep != null && (sep !in wordSeparators || splitsCleanly(credit, buf.toString(), i + sep.length))) {
                flush(); i += sep.length; continue
            }
        }
        buf.append(c); i++
    }
    flush()
    val seen = HashSet<String>()
    return parts.map { cleanArtistName(it) }.filter { it.isNotBlank() && seen.add(it.lowercase()) }
}

private val wordSeparators = setOf(" x ", " vs ", " vs. ")

/** "x" and "vs" split only between two names that both start with a capital. */
private fun splitsCleanly(all: String, before: String, afterStart: Int): Boolean {
    val after = all.substring(afterStart).takeWhile { it != ',' && it != '&' && it != ';' }.trim()
    val b = before.trim()
    if (b.isEmpty() || after.isEmpty()) return false
    return b.first().isUpperCase() && after.first().isUpperCase()
}

/** The words a name sorts by: lowercase, without leading symbols or "The ", so "$uicideboy$" sorts under U and "The Beatles" under B. */
fun nameSortKey(name: String): String {
    val t = name.lowercase().dropWhile { !it.isLetterOrDigit() }.removePrefix("the ").trim()
    return t.ifEmpty { name.lowercase() }
}

/** The letter a name is filed under in an A-Z index: its first letter, "#" for digits and names with no letters. */
fun nameIndexLetter(name: String): Char {
    val c = nameSortKey(name).firstOrNull() ?: return '#'
    return if (c.isLetter()) c.uppercaseChar() else '#'
}

/** What albums group by: the cleaned name without capitals, spaces or punctuation ("WAKE UP!" = "Wake Up!", "Your Name." = "Your Name"). */
fun albumKey(raw: String): String {
    val clean = cleanAlbumName(raw)
    return comparableText(clean).ifEmpty { clean.lowercase() }
}

/**
 * One name per kind of music, for grouping. Sources name genres differently ("Hip-Hop/Rap", "Rap/Hip Hop", "Rap"), in other languages
 * (華語流行樂 is Mandopop) and sometimes with junk ("Genre:"). Rules are tried in order on the lower-cased name; the first part of a
 * list ("Alternative; Pop") is used. Null for no genre. The stored genre is left as it is: this only decides how songs are grouped.
 */
fun genreFamily(raw: String?): String? {
    val first = raw?.split(';', ',')?.map { it.trim() }?.firstOrNull { it.isNotEmpty() && !it.endsWith(':') } ?: return null
    val g = first.lowercase()
    if (raw.lowercase().contains("karaoke")) return "Karaoke"
    // Music without singing made for films, games and shows (scores, OSTs, background music) is Instrumental; the films' songs stay Soundtrack.
    if (raw.lowercase().let { it.contains("score") || it.contains("instrumental") || it.contains("bgm") || it.contains("background music") }) return "Instrumental"
    if (raw.lowercase().let { it.contains("soundtrack") || it.contains("film") }) {
        return if (g.contains("anime")) "Anime" else "Soundtrack"
    }
    genreTranslations[first]?.let { return it }
    for ((words, family) in genreRules) if (words.any { g.contains(it) }) return family
    return first.replaceFirstChar { it.uppercase() }
}

/**
 * Store genres that say who the music is for rather than how it sounds: Apple files whole catalogues as Christian or Worldwide by label or market,
 * so a Christian R&B love song lands next to hymns. A song with one of these is checked against another source's style.
 */
fun isLabelGenre(raw: String?): Boolean {
    val g = raw?.lowercase()?.trim() ?: return false
    return g in setOf("christian", "christian & gospel", "inspirational", "worldwide", "world", "asian music", "asia", "regional indian", "international/far east & asia")
}

/** Names that are not in English, as the stores of other countries send them. */
private val genreTranslations = mapOf(
    "華語流行樂" to "Mandopop", "流行樂" to "Mandopop", "台灣流行樂" to "Mandopop", "國語流行" to "Mandopop",
    "日本流行樂" to "J-Pop", "ポップ" to "J-Pop", "J-ポップ" to "J-Pop", "アニメ" to "Anime", "搖滾" to "Rock", "ロック" to "Rock",
    "ホリデー" to "Holiday", "韓國流行樂" to "K-Pop", "K-ポップ" to "K-Pop",
)

/** Families by words in the name, most specific first ("hip" before "pop", "j-pop" before "pop"). */
private val genreRules = listOf(
    listOf("hip-hop", "hip hop", "rap") to "Hip-Hop & Rap",
    listOf("r&b", "soul", "rnb") to "R&B & Soul",
    listOf("j-pop", "jpop", "japan") to "J-Pop",
    listOf("k-pop", "kpop") to "K-Pop",
    listOf("mandopop", "cantopop", "c-pop") to "Mandopop",
    listOf("anime", "video game") to "Anime",
    listOf("bollywood") to "Bollywood",
    listOf("punjabi") to "Punjabi",
    listOf("indian") to "Indian",
    listOf("phonk") to "Phonk",
    listOf("funk") to "Funk",
    listOf("latin", "latino", "tropical", "bolero", "tex-mex", "sertanejo", "spanish", "reggaeton", "brazilian") to "Latin",
    listOf("afro", "amapiano", "african") to "Afrobeats",
    listOf("metal", "hardcore") to "Metal",
    // Club music (EDM) apart from listening electronic music (electronica, IDM, synth).
    listOf("edm", "house", "techno", "trance", "dubstep", "drum'n'bass", "drum and bass", "jungle", "breakbeat", "hardstyle", "big room", "future bass") to "EDM",
    listOf("electro", "idm", "synth") to "Electronic",
    listOf("ambient", "new age", "downtempo") to "Ambient",
    listOf("folk", "americana") to "Folk",
    listOf("alternative", "indie") to "Alternative",
    listOf("classical") to "Classical",
    listOf("jazz") to "Jazz",
    // One group for religious music of every tradition (the owner's choice). A song only labelled so by a store is re-filed by its sound (see isLabelGenre).
    listOf("gospel", "christian", "worship", "praise", "sufi", "qawwali", "devotional", "spiritual", "bhajan", "kirtan") to "Devotional",
    listOf("world", "worldwide", "asian", "asia", "international", "caribbean") to "World",
    listOf("rock") to "Rock",
    listOf("pop", "adult contemporary") to "Pop",
    listOf("dance") to "Dance",
)
