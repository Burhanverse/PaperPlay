package io.max.paperplay.platform.linux

/**
 * Well-known Linux library and plugin search directories across Arch, Debian/Ubuntu, and Fedora.
 */
object LinuxLibraryPaths {
    val mpvSystemLibDirs: List<String> = listOf(
        "/usr/lib",
        "/usr/lib64",
        "/usr/lib/x86_64-linux-gnu",
        "/usr/lib/aarch64-linux-gnu",
        "/usr/local/lib",
    )

    val vlcSystemLibDirs: List<String> = listOf(
        "/usr/lib",
        "/usr/lib64",
        "/usr/lib/x86_64-linux-gnu",
        "/usr/lib/aarch64-linux-gnu",
        "/usr/local/lib",
        "/snap/vlc/current/usr/lib",
    )

    val vlcSystemPluginDirs: List<String> = listOf(
        "/usr/lib/vlc/plugins",
        "/usr/lib/x86_64-linux-gnu/vlc/plugins",
        "/usr/lib/aarch64-linux-gnu/vlc/plugins",
        "/usr/lib64/vlc/plugins",
    )
}
