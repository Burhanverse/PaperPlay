import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvm()
    jvmToolchain(17)
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":ui"))
            implementation(project(":core"))
            implementation(project(":player"))
            implementation(project(":platformLinux"))
            implementation(compose.desktop.currentOs)
            implementation(libs.coroutines.swing)
            implementation(libs.jna)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

val packagingResources = layout.buildDirectory.dir("packagingResources")

// libvlc (git-ignored; the full copy stays in src/jvmMain/resources/vlc) is staged here with only the audio plugins
// the player needs, so the image carries about 25 MB of VLC instead of 40. TDLib comes from PAPERPLAY_TDLIB, else desktopApp/third_party/tdlib.
// To keep another plugin, add it to vlcKeep. Format check after any change: one FLAC, one M4A/AAC, MP3, Opus, OGG, WAV, WMA, ALAC.
val vlcKeep = mapOf(
    "access" to setOf("filesystem", "http", "tcp", "idummy", "imem", "access_concat"),
    "audio_filter" to setOf(
        "audio_format", "equalizer", "gain", "remap", "scaletempo", "scaletempo_pitch", "simple_channel_mixer",
        "trivial_channel_mixer", "ugly_resampler", "speex_resampler", "mono", "headphone_channel_mixer",
        "normvol", // Normalise
    ),
    "audio_mixer" to setOf("float_mixer", "integer_mixer"),
    "audio_output" to setOf("mmdevice", "wasapi", "directsound", "waveout", "adummy", "amem"),
    "codec" to setOf("avcodec", "vorbis", "opus", "faad", "mpg123", "flac", "lpcm", "adpcm", "g711", "araw", "mft"),
    "demux" to setOf("aiff", "asf", "au", "caf", "es", "flacsys", "mkv", "mp4", "mpc", "ogg", "playlist", "rawaud", "tta", "wav"),
    "misc" to setOf("logger", "xml"),
    // These files are named libpacketizer_<name>_plugin.dll. Without them FLAC, MP3 and AAC do not open in libvlc
    // (the PC's music visual decoder then reads nothing, so "Move with the music" and Standby stayed still).
    "packetizer" to setOf("packetizer_copy", "packetizer_flac", "packetizer_mpeg4audio", "packetizer_mpegaudio",
        "packetizer_a52", "packetizer_dts", "packetizer_mlp"),
    "stream_filter" to setOf("cache_block", "cache_read", "inflate", "prefetch", "skiptags"),
)
fun vlcWanted(path: String): Boolean {
    val p = path.replace("\\", "/").removePrefix("windows/")
    if (!p.startsWith("plugins/")) return true // libvlc.dll, libvlccore.dll and any helper DLL
    val parts = p.removePrefix("plugins/").split('/')
    if (parts.size < 2) return false
    val keep = vlcKeep[parts[0]] ?: return false
    return parts[1].removePrefix("lib").removeSuffix("_plugin.dll") in keep
}

val isWindowsHost = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
val isLinuxHost = System.getProperty("os.name").orEmpty().contains("linux", ignoreCase = true)

val stagePackagingResources = tasks.register<Copy>("stagePackagingResources") {
    doFirst { delete(packagingResources) } // Copy never removes stale files
    val targetOsDir = when {
        isWindowsHost -> "windows"
        isLinuxHost -> "linux"
        else -> "macos"
    }
    into(packagingResources.map { it.dir(targetOsDir) })
    val tdlib = file(System.getenv("PAPERPLAY_TDLIB") ?: "third_party/tdlib")
    val engine = file("../engine/target/release")
    if (isWindowsHost) {
        from("src/jvmMain/resources/vlc") {
            into("vlc")
            eachFile { if (!file.isDirectory && !vlcWanted(relativePath.pathString.removePrefix("vlc/").removePrefix("vlc\\"))) exclude() }
            includeEmptyDirs = false
        }
        // A kept name that matches no file is a silent hole in the package (all packetizers were once dropped this way).
        doLast {
            val plugins = packagingResources.get().dir("windows/vlc/windows/plugins").asFile
            if (!plugins.isDirectory) return@doLast
            val missing = vlcKeep.flatMap { (dir, names) ->
                names.filter { !File(plugins, "$dir/lib${it}_plugin.dll").exists() }.map { "$dir/$it" }
            }
            if (missing.isNotEmpty()) throw GradleException("vlcKeep names with no plugin file: $missing")
        }
        // libmpv (git-ignored, see HANDOVER.md) for the optional mpv engine; without it the player stays on VLC.
        from("src/jvmMain/resources/mpv") { into("mpv") }
        if (tdlib.exists()) from(tdlib) { into("native"); include("*.dll") }
        // The equalizer's maths (cargo build --release in engine/); without it the curve is flat and there is no automatic preamp.
        if (File(engine, "engine.dll").exists()) from(engine) { into("native"); include("engine.dll") }
        else logger.warn("engine/target/release/engine.dll not found; run cargo build --release in engine/")
    } else if (isLinuxHost) {
        if (tdlib.exists()) from(tdlib) { into("native"); include("*.so", "*.so.*") }
        if (File(engine, "libengine.so").exists()) from(engine) { into("native"); include("libengine.so") }
        else logger.warn("engine/target/release/libengine.so not found; run cargo build --release in engine/")
        from("packaging/linux") { include("paperplay.desktop", "io.max.paperplay.metainfo.xml") }
        from("src/jvmMain/resources") { include("icon.png") }
    }
}
// libvlc 3 rescans every plugin at start unless plugins/plugins.dat exists. vlc-cache-gen.exe (from a local VLC install)
// builds it against the trimmed folder. Without VLC installed the step is skipped and the app scans (and, once the
// player is released, caches) at runtime instead.
stagePackagingResources.configure {
    doLast {
        val vlcDir = packagingResources.get().dir("windows/vlc/windows").asFile
        if (!File(vlcDir, "plugins").isDirectory) return@doLast
        val gen = listOfNotNull(System.getenv("PAPERPLAY_VLC"), "C:/Program Files/VideoLAN/VLC", "C:/Program Files (x86)/VideoLAN/VLC")
            .map { File(it, "vlc-cache-gen.exe") }.firstOrNull { it.exists() }
        if (gen == null) { logger.warn("vlc-cache-gen.exe not found; plugins.dat not generated"); return@doLast }
        // The tool loads each plugin, which needs libvlccore.dll beside it, so run a copy from the staged folder.
        val local = File(vlcDir, "vlc-cache-gen.exe")
        gen.copyTo(local, overwrite = true)
        try {
            val proc = ProcessBuilder(local.path, File(vlcDir, "plugins").path).directory(vlcDir).redirectErrorStream(true).start()
            proc.inputStream.readBytes()
            proc.waitFor()
            if (!File(vlcDir, "plugins/plugins.dat").exists()) logger.warn("vlc-cache-gen ran but wrote no plugins.dat")
        } finally { local.delete() }
    }
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(stagePackagingResources) }

// libvlc is shipped through appResourcesRootDir; keeping a second copy inside the app jar doubled it.
tasks.named<ProcessResources>("jvmProcessResources") { exclude("vlc/**", "mpv/**") }

// jlink in the Compose plugin leaves the runtime image uncompressed; ask for ZIP (about half the size).
afterEvaluate {
    tasks.matching { it.name == "createRuntimeImage" || it.name == "createReleaseRuntimeImage" }.configureEach {
        val prop = javaClass.methods.firstOrNull { it.name.startsWith("getCompressionLevel") }?.invoke(this)
        @Suppress("UNCHECKED_CAST")
        (prop as? org.gradle.api.provider.Property<Any>)?.let { p ->
            val level = Class.forName("org.jetbrains.compose.desktop.application.internal.RuntimeCompressionLevel")
            p.set(level.enumConstants.first { it.toString() == "ZIP" })
        }
    }
}

compose.desktop {
    application {
        mainClass = "io.max.paperplay.desktop.MainKt"
        // CI: Gradle itself runs on a downloaded JDK 25 without jmods, and ProGuard reads the JDK classes from the jmods of this home.
        System.getenv("PAPERPLAY_JAVA_HOME")?.let { javaHome = it }
        // Without limits the JVM grows its heap to a quarter of the machine's RAM and keeps it. Serial GC needs no extra GC threads or
        // regions, and the free-ratio flags hand unused heap back to the OS.
        // 32M was too small for the covers and blur: Skia dropped tiles and covers showed grey blocks.
        jvmArgs += listOf("-Xms32m", "-Xmx448m", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=30", "-Xss512k", "-XX:MaxDirectMemorySize=128m", "-XX:ReservedCodeCacheSize=64m", "-XX:MaxMetaspaceSize=160m", "-Xshare:auto", "-Dpaperplay.version=${rootProject.extra["appVersion"]}", "-Dskiko.gpu.resourceCacheLimit=128M")
        buildTypes.release.proguard {
            isEnabled.set(true)
            obfuscate.set(false)
            optimize.set(false)
            configurationFiles.from(project.file("proguard-rules.pro"))
        }
        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
            )
            packageName = "PaperPlay"
            // The installers need plain MAJOR.MINOR.PATCH, so a beta number is dropped here and stays in the file name.
            packageVersion = (rootProject.extra["appVersion"] as String).substringBefore("-")
            // The packaged runtime only holds the modules named here: JDBC (the library database), naming and TLS.
            modules("java.sql", "java.management", "java.naming", "jdk.unsupported", "jdk.crypto.ec", "jdk.httpserver")
            // dbus-java's SASL EXTERNAL auth uses com.sun.security.auth.module.UnixSystem on Linux.
            if (System.getProperty("os.name").orEmpty().lowercase().contains("linux")) {
                modules("jdk.security.auth")
            }
            windows {
                iconFile.set(project.file("src/jvmMain/resources/app.ico"))
                menu = true
                shortcut = true
            }
            linux {
                iconFile.set(project.file("src/jvmMain/resources/icon.png"))
                packageName = "paperplay"
                menuGroup = "AudioVideo"
                appCategory = "AudioVideo"
                debMaintainer = "PaperPlay Contributors <noreply@users.noreply.github.com>"
                debPackageVersion = (rootProject.extra["appVersion"] as String).substringBefore("-")
            }

            // Bundle the curated libvlc runtime so the app plays FLAC, ALAC,
            // AAC, MP3, Opus, Vorbis, WAV, AIFF, and all other audio formats
            // without requiring VLC to be installed on the user's machine.
            //
            // The resources directory layout mirrors src/jvmMain/resources/:
            //   vlc/windows/   <- libvlc.dll, libvlccore.dll, plugins/
            //   vlc/macos/     <- libvlc.dylib, libvlccore.dylib, plugins/   (future)
            //   vlc/linux/     <- libvlc.so, libvlccore.so, plugins/         (future)
            //
            // VlcLoader in the player module reads compose.application.resources.dir
            // at runtime to locate the correct platform sub-folder.
            // Compose copies only the common/ and windows/ folders of this root into the app. The local libvlc runtime
            // and TDLib are staged into windows/ by stagePackagingResources below.
            appResourcesRootDir.set(packagingResources)
        }
    }
}

// sqlite-jdbc and JNA ship natives for every OS; keep only the current host OS/arch natives in the packaged image.
fun stripForeignNatives(jar: File) {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    val arch = System.getProperty("os.arch").orEmpty().lowercase()
    val (sqliteKeep, jnaKeep) = when {
        os.startsWith("windows") -> "Windows/x86_64/" to "win32-x86-64/"
        os.startsWith("linux") && (arch == "amd64" || arch == "x86_64") -> "Linux/x86_64/" to "linux-x86-64/"
        os.startsWith("linux") && (arch == "aarch64" || arch == "arm64") -> "Linux/aarch64/" to "linux-aarch64/"
        else -> return
    }
    val drop = Regex("^(org/sqlite/native/(?!${Regex.escape(sqliteKeep)}).*|com/sun/jna/(?!${Regex.escape(jnaKeep)})[a-z0-9-]+-[a-z0-9-]+/.*)$")
    val tmp = File(jar.path + ".tmp")
    ZipFile(jar).use { zf ->
        ZipOutputStream(tmp.outputStream().buffered()).use { out ->
            for (e in zf.entries()) {
                if (e.isDirectory || drop.matches(e.name) && !e.name.endsWith(".class")) continue
                out.putNextEntry(ZipEntry(e.name))
                zf.getInputStream(e).use { it.copyTo(out) }
                out.closeEntry()
            }
        }
    }
    jar.delete(); tmp.renameTo(jar)
}
afterEvaluate {
    tasks.matching { it.name == "createDistributable" || it.name == "createReleaseDistributable" }.configureEach {
        doLast {
            outputs.files.files.flatMap { d -> d.walkTopDown().filter { it.isFile && Regex("(sqlite-jdbc|jna(-jpms)?)-.*[.]jar").matches(it.name) }.toList() }
                .forEach(::stripForeignNatives)
        }
    }
}
