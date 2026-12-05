package io.max.paperplay.ui.app

/** A single option inside a settings page, so Settings search finds it and opens the page that holds it. */
internal class SettingHit(val title: String, val page: String, val extra: String = "")

private fun h(title: String, page: String, extra: String = "") = SettingHit(title, page, extra)

// chisle: written by hand; add a line here when a page gets a new option worth finding by name.
internal val settingHits = listOf(
    h("App style", "look_style", "modern default"), h("Icons", "look_style", "tabler material expressive"),
    h("Full-screen player", "look_style", "player style modern default"),
    h("Theme", "look_colours", "light dark system"), h("True black", "look_colours", "amoled dark"),
    h("Colours from", "look_colours", "accent colour color song cover wallpaper dynamic monet"),
    h("Background", "look_background", "wallpaper gradient animated cover"),
    h("Backdrop blur", "look_player", "player background"), h("Buttons", "look_player", "player solid glass outline"),
    h("Own button corners", "look_player", "player round square"), h("Icon colour", "look_player", "player gradient themed"),
    h("Coloured play button", "look_player"), h("Progress bar", "look_player", "seek aurora squiggly wave"),
    h("Move with the music", "look_player", "aurora visualizer bass beat"),
    h("All corners", "look_shapes", "corner radius round shape"),
    h("Floating bar", "look_bars", "navigation bar dock"), h("Layout", "look_bars", "navigation pill dock"),
    h("Reduce motion", "look_motion", "animation"), h("Home animation", "look_motion"),
    h("All parts", "glass", "glass frosted blur material look"),
    h("Blur the background", "glass", "glass frosted"), h("Blur", "glass", "glass frosted radius"),
    h("Refraction", "glass", "glass lens"), h("Tint", "glass", "glass"), h("Colour saturation", "glass", "glass"),
    h("Depth effect", "glass", "glass"), h("Colour fringing", "glass", "glass chromatic"), h("Edge line width", "glass", "glass edge brightness"),
    h("Outer shadow size", "glass", "glass"), h("Inner glow size", "glass", "glass"),
    h("Channels and chats", "channels"), h("Bots", "bots", "extra bot token api"), h("Your account", "account", "login phone qr"),
    h("Activity log", "log"), h("Log out", "telegram", "bot account delete data"),
    h("Scan library", "repair", "rescan reading speed messages per request"), h("Find duplicates", "dupes", "delete"),
    h("Sort General", "sort"), h("Fix compilation covers", "library"), h("Remove songs gone from Telegram", "library"), h("Forget deleted songs", "library"),
    h("Fast song info", "library"), h("Fill in missing info in the background", "library", "metadata"),
    h("Song info left", "missing", "tags"), h("Music folders", "folders", "local"), h("Offline mode", "library", "airplane no internet local downloaded"), h("Recover songs the bot cannot read", "recover"),
    h("Saved export lists", "exports"), h("Mixes and learning", "mixlearn", "taste clear learned"), h("Refresh daily mixes", "mixlearn", "rebuild mixes"), h("Excluded from mixes", "nevermixes", "never in mixes rejected"), h("Smart Shuffle", "mixlearn", "flow rediscovery shuffle"), h("Audio analysis", "mixlearn", "analysed songs features"), h("Weather", "weather", "city mix"),
    h("Upload songs", "uploadhub"), h("Uploads at once", "uploads", "parallel"), h("Upload more slowly", "uploads"),
    h("Skip songs already in my library", "uploads"),
    h("Use the mpv audio engine", "listening", "mpv"), h("Bit-perfect", "usb_audio", "dac exclusive"), h("USB DAC", "usb_audio"),
    h("Allow EQ in USB exclusive mode", "usb_audio"), h("Listening statistics", "stats", "plays"), h("Rewind", "rewind", "wrapped year top songs artists favourites"), h("ListenBrainz", "listenbrainz", "scrobble"),
    h("Equalizer", "eq", "parametric autoeq"), h("Even out loudness", "listening", "replaygain normalize"), h("Crossfade", "listening", "fade blend overlap gapless transition"),
    h("Earphone correction profile", "eq", "autoeq headphone"), h("Restore last session", "listening", "queue resume"),
    h("Taskbar player buttons", "listening"),
    h("Keep running in the background", "devices", "battery"), h("Permissions", "permissions"), h("Connection", "conn", "lan"), h("Telegram sync", "tgsync", "sync devices channel passcode account cloud listening sound"),
    h("Delete sync data from Telegram", "tgsync", "sync channel"),
    h("Network play", "netplay"),
    h("Cache limit", "storage", "size"), h("Cache manager", "cache"), h("Clear cache", "storage"), h("Shrink covers", "storage"),
    h("Save backup", "storage", "export"), h("Restore from file", "storage", "backup import"),
    h("Change log", "changelog", "version updates release notes"),
)
