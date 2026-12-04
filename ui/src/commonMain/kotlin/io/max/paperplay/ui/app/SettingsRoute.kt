package io.max.paperplay.ui.app

internal enum class SettingsRoute(val id: String) {
    Style("style"),
    LookStyle("look_style"),
    LookColours("look_colours"),
    LookBackground("look_background"),
    LookPlayer("look_player"),
    LookShapes("look_shapes"),
    LookBars("look_bars"),
    LookMotion("look_motion"),
    Nav("nav"),
    Glass("glass"),
    Telegram("telegram"),
    Library("library"),
    Mixes("mixes"),
    Uploads("uploads"),
    Spotify("spotify"),
    Listening("listening"),
    Stats("stats"),
    Rewind("rewind"),
    ListenBrainz("listenbrainz"),
    Eq("eq"),
    UsbAudio("usb_audio"),
    UsbProbe("usb_probe"),
    MotionLab("motion_lab"),
    Devices("devices"),
    Storage("storage"),
    Channels("channels"),
    Bots("bots"),
    Credentials("credentials"),
    Profile("profile"),
    MixLearn("mixlearn"),
    NeverMixes("nevermixes"),
    Weather("weather"),
    About("about"),
    Changelog("changelog"),
    Permissions("permissions"),
    Conn("conn"),
    TgSync("tgsync"),
    Netplay("netplay"),
    Log("log"),
    Repair("repair"),
    Recover("recover"),
    Folders("folders"),
    Cache("cache"),
    Dupes("dupes"),
    Exports("exports"),
    Sort("sort"),
    Missing("missing"),
    UploadHub("uploadhub"),
    Account("account"),
    Index("index");

    companion object {
        private val byId = entries.associateBy { it.id }

        fun fromId(id: String): SettingsRoute? = byId[id]
    }
}

internal fun resolveSettingsTitle(page: String?): String? {
    if (page == null) return null
    return categories.firstOrNull { it.id == page }?.title ?: settingsPageTitle(page)
}
