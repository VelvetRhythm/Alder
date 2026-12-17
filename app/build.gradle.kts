import java.util.Properties
import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
}

// Framework Views only, like Plume. Media3, FFmpeg and Nuvio Engine handle playback.
android {
    namespace = "dev.alder"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.alder.velvetrhythm"
        minSdk = 23
        targetSdk = 36
        versionCode = 9
        versionName = "1.4.1"
        // TVs are ARM; the x86 builds of ffmpeg's native code would only add size.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    // Release key lives outside the repo; keystore.properties (git-ignored) points at it. Without that file
    // (a fresh clone) release builds fall back to the debug key, so anyone can still build and sideload.
    val keys = rootProject.file("keystore.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
        }
        if (keys != null) create("release") {
            storeFile = file(keys.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        // Debug builds use the release key when it is here, so they install as an update over the TV's release build.
        debug { signingConfigs.findByName("release")?.let { signingConfig = it } }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // -PdebugKey: an optimised build that installs over a debug one on a test TV (same key, data kept).
            signingConfig = signingConfigs.findByName("release")?.takeUnless { project.hasProperty("debugKey") }
                ?: signingConfigs.getByName("debug").also {
                    // A release with the debug key can't update the published app: say so, so it isn't published by mistake.
                    if (keys == null) logger.warn("keystore.properties not found: release builds use the debug key")
                }
        }
    }
}

// CHANGELOG.md goes into the app as an asset, so "What's new" shows the notes for the version installed, offline.
abstract class ChangelogAsset : DefaultTask() {
    @get:InputFile abstract val changelog: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        changelog.get().asFile.copyTo(outputDir.get().file("CHANGELOG.md").asFile, overwrite = true)
    }
}

val changelogAsset = tasks.register<ChangelogAsset>("changelogAsset") {
    changelog.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
}

androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(changelogAsset, ChangelogAsset::outputDir) }
}

// Media3 stays on the version Jellyfin's ffmpeg decoder is built against: its native glue targets one exact release.
val media3 = "1.9.0"

val torrentEngineVersion = "0.1.6"
val torrentEngineFile = "nuvio-engine-android-$torrentEngineVersion.aar"
val torrentEngine = tasks.register("downloadTorrentEngine") {
    val artifact = layout.buildDirectory.file("dependencies/$torrentEngineFile")
    val sha256 = "66b049a3625bfdc39c3b5d25a0af9bbc127c530512617e9f57cd988c019d33d6"
    inputs.property("sha256", sha256)
    outputs.file(artifact)
    doLast {
        val file = artifact.get().asFile
        fun matches(bytes: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == sha256
        if (file.isFile && matches(file.readBytes())) return@doLast
        check(!gradle.startParameter.isOffline) { "Build online once to download $torrentEngineFile." }
        val url = "https://github.com/NuvioMedia/nuvio-engine/releases/download/v$torrentEngineVersion/$torrentEngineFile"
        val connection = URI(url).toURL().openConnection().apply {
            connectTimeout = 20_000
            readTimeout = 30_000
        }
        val bytes = connection.getInputStream().use { it.readBytes() }
        check(matches(bytes)) { "$torrentEngineFile failed SHA-256 verification." }
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
    }
}

dependencies {
    implementation(files(torrentEngine))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3") // live and sports addons stream HLS
    implementation("androidx.media3:media3-ui:$media3")
    // Software audio for what TVs can't decode themselves (DTS, TrueHD), so those files still have sound.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:$media3+1")
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in local unit tests; the real one lets tests parse add-on and IMDb responses.
    testImplementation("org.json:json:20240303")
}
