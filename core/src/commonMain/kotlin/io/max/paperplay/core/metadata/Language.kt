package io.max.paperplay.core.metadata

/**
 * The languages a piece of text is probably in, from the scripts it is written in. Latin letters say nothing (English, Spanish and a
 * Hindi title in English letters look the same), so text in them gives an empty list. A text of Chinese characters only could be
 * Chinese or Japanese, so it gives both.
 */
fun languagesOfText(vararg texts: String): List<String> {
    var kana = false; var hangul = false; var han = false
    val found = LinkedHashSet<String>()
    for (t in texts) for (ch in t) {
        when (ch.code) {
            in 0x3040..0x30FF, in 0x31F0..0x31FF, in 0xFF66..0xFF9F -> kana = true
            in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> hangul = true
            in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> han = true
            in 0x0900..0x097F -> found += "Hindi"
            in 0x0980..0x09FF -> found += "Bengali"
            in 0x0A00..0x0A7F -> found += "Punjabi"
            in 0x0A80..0x0AFF -> found += "Gujarati"
            in 0x0B80..0x0BFF -> found += "Tamil"
            in 0x0C00..0x0C7F -> found += "Telugu"
            in 0x0C80..0x0CFF -> found += "Kannada"
            in 0x0D00..0x0D7F -> found += "Malayalam"
            in 0x0600..0x06FF, in 0x0750..0x077F -> found += "Arabic"
            in 0x0400..0x04FF -> found += "Russian"
            in 0x0E00..0x0E7F -> found += "Thai"
            in 0x0590..0x05FF -> found += "Hebrew"
            in 0x0370..0x03FF -> found += "Greek"
        }
    }
    val out = ArrayList<String>()
    if (kana) out += "Japanese"
    if (hangul) out += "Korean"
    if (han && !kana && !hangul) { out += "Chinese"; out += "Japanese" }
    out += found
    return out
}

private val topicWords = listOf(
    "japanese" to "Japanese", "j-pop" to "Japanese", "jpop" to "Japanese",
    "korean" to "Korean", "k-pop" to "Korean", "kpop" to "Korean",
    "bollywood" to "Hindi", "hindi" to "Hindi",
    "mollywood" to "Malayalam", "malayalam" to "Malayalam",
    "tollywood" to "Telugu", "telugu" to "Telugu",
    "kollywood" to "Tamil", "tamil" to "Tamil",
    "kannada" to "Kannada", "sandalwood" to "Kannada",
    "punjabi" to "Punjabi", "bengali" to "Bengali", "bangla" to "Bengali", "gujarati" to "Gujarati",
    "spanish" to "Spanish", "latin" to "Spanish", "french" to "French", "german" to "German",
    "arabic" to "Arabic", "turkish" to "Turkish", "russian" to "Russian",
    "chinese" to "Chinese", "mandarin" to "Chinese", "c-pop" to "Chinese", "cpop" to "Chinese",
    "hollywood" to "English", "english" to "English",
)

/** The language a Telegram topic is named for ("Japanese", "Bollywood", "Mollywood"), or null if its name says none. */
fun topicLanguage(topicName: String): String? {
    val n = topicName.lowercase()
    return topicWords.firstOrNull { (word, _) -> word in n }?.second
}

/** Words that may stand around a language in a search ("japanese songs", "lang:hindi") and mean nothing by themselves. */
val languageFiller = setOf("song", "songs", "music", "in", "lang", "language", "tracks", "track")

/** True when [word] (lower case, the start of a language is enough) names one of [languages]. */
fun languageMatches(word: String, languages: Collection<String>): Boolean = word.length >= 3 && languages.any { it.lowercase().startsWith(word) }

private val titleTags = listOf(
    "tamil" to "Tamil", "telugu" to "Telugu", "malayalam" to "Malayalam", "kannada" to "Kannada", "hindi" to "Hindi",
    "punjabi" to "Punjabi", "japanese" to "Japanese", "korean" to "Korean", "english" to "English", "spanish" to "Spanish",
)

// Common words of each language as sung, written in Latin letters (Hindi and Japanese lyrics often are).
private val commonWords = mapOf(
    "English" to "the you i and to me my it is in that your love be on all of so we don't i'm know what",
    "Hindi" to "hai main mera meri tera teri dil nahi tu tum hum ke ko se jo yeh kya mujhe tujhe hain ho na bhi",
    "Japanese" to "no wa ga wo ni de kimi boku watashi yo ne mo ka koto naka kokoro sora ima mada itsumo dake",
    "Spanish" to "que el la de yo y tu mi te no es en me lo por un una con",
    "French" to "je tu et le la les de que pas moi toi est dans un une mon",
    "Portuguese" to "que eu você não de e o a meu minha com é do da",
    "German" to "ich du und die der das nicht ist mein mich dich ein",
).mapValues { it.value.split(' ').toSet() }

private val timeTag = Regex("""\[[^\]]*]""")
private val latinWord = Regex("""[a-zà-ÿ']+""")

/**
 * The language a song is sung in, or null when unsure: a tag in its title ("(Tamil)", "Japanese Version") first, then the writing
 * of its lyrics when most of their letters are in one script (Urdu apart from Arabic by its own letters), then, for lyrics in Latin
 * letters, the language whose common words they use clearly most. Only the first 2,000 characters of the lyrics are read.
 */
fun songLanguage(title: String, lyrics: String?): String? {
    val t = title.lowercase()
    titleTags.firstOrNull { (w, _) -> "($w" in t || "[$w" in t || "$w version" in t || "$w ver" in t }?.let { return it.second }
    val text = timeTag.replace(lyrics?.take(2000) ?: return null, "")
    val letters = text.count { it.isLetter() }
    val native = text.filter { it.isLetter() && it.code > 0x24F }
    if (native.length >= 20 && native.length * 10 >= letters * 4) {
        val langs = languagesOfText(native)
        if ("Arabic" in langs && native.any { it.code in urduLetters }) return "Urdu"
        return langs.firstOrNull()
    }
    val words = latinWord.findAll(text.lowercase()).map { it.value }.toList()
    if (words.size < 30) return null
    val scores = commonWords.mapValues { (_, set) -> words.count { it in set }.toDouble() / words.size }.entries.sortedByDescending { it.value }
    val (best, second) = scores[0] to scores[1]
    return best.key.takeIf { best.value > 0.10 && best.value >= second.value * 1.5 }
}

private val urduLetters = setOf(0x0679, 0x0688, 0x0691, 0x06BA, 0x06BE, 0x06C1, 0x06D2)

private val languageCache = HashMap<String, Pair<Int, String?>>()

/** [songLanguage] of a library song, kept per song until its title or lyrics change (lists ask for every song often). */
fun songLanguage(s: io.max.paperplay.core.library.Song): String? {
    val key = 31 * s.title.hashCode() + (s.lyrics?.length ?: -1)
    synchronized(languageCache) { languageCache[s.unique_id]?.takeIf { it.first == key }?.let { return it.second } }
    val lang = songLanguage(s.title, s.lyrics)
    synchronized(languageCache) { languageCache[s.unique_id] = key to lang }
    return lang
}
