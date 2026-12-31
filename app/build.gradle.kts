import java.net.URI
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val onibiProperties = providers.fileContents(rootProject.layout.projectDirectory.file(".onibi-local.properties"))
    .asText.orElse("").map { contents ->
        Properties().apply { load(contents.reader()) }
    }.get()
val traktClientId = onibiProperties.getProperty("traktClientId", "").trim()
require(traktClientId.isEmpty() || traktClientId.matches(Regex("[A-Za-z0-9_-]{16,128}"))) {
    "Set traktClientId in .onibi-local.properties to a valid public Trakt client ID."
}
// The APK only contains the public Onibi endpoint. Private credentials stay on the server.
val tmdbBackendUrl = onibiProperties.getProperty("tmdbBackendUrl", "https://onibi-metadata.vercel.app/api/tmdb").trim()
if (tmdbBackendUrl.isNotEmpty()) {
    val uri = runCatching { URI(tmdbBackendUrl) }.getOrNull()
    require(uri != null && uri.scheme == "https" && uri.host != null && uri.port in listOf(-1, 443) &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null && uri.rawPath == "/api/tmdb"
    ) { "Set tmdbBackendUrl in .onibi-local.properties to the HTTPS /api/tmdb endpoint." }
}

android {
    namespace = "tv.onibi.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "tv.onibi.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 10032
        versionName = "1.1.1"
        resValue("string", "app_name", "Onibi")
        // Both APKs use the same public discovery and pairing settings.
        buildConfigField("String", "TRAKT_CLIENT_ID", "\"$traktClientId\"")
        buildConfigField("String", "TMDB_BACKEND_URL", "\"$tmdbBackendUrl\"")
    }

    buildFeatures { buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }

    val sideBySide = providers.gradleProperty("onibiSideBySide").orNull == "true"
    buildTypes {
        release {
            isDebuggable = false
        }
        // A non-debuggable build for devices that still have a differently signed Onibi.
        create("playback") {
            initWith(getByName("release"))
            applicationIdSuffix = ".playback"
            resValue("string", "app_name", "Onibi Playback")
            matchingFallbacks += listOf("release")
        }
        debug {
            if (sideBySide) {
                applicationIdSuffix = ".test"
                resValue("string", "app_name", "Onibi Test")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The release workflow can raise Playback's code above the last published update.
// Local builds and the standard app retain the version declared above.
androidComponents {
    val playbackFloor = providers.gradleProperty("onibiPlaybackVersionFloor").map(String::toInt)
    onVariants(selector().withBuildType("playback")) { variant ->
        if (playbackFloor.isPresent) {
            val next = maxOf(requireNotNull(android.defaultConfig.versionCode), playbackFloor.get())
            require(next in 1..2_100_000_000)
            // CI supplies last published code + 1. Failed attempts never consume a patch.
            val baseline = requireNotNull(android.defaultConfig.versionCode)
            val name = requireNotNull(android.defaultConfig.versionName)
            val patch = name.substringAfterLast('.').toInt() + (next - baseline)
            variant.outputs.forEach { output ->
                output.versionCode.set(next)
                output.versionName.set(name.substringBeforeLast('.') + "." + patch)
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val media3Version = "1.8.1"
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.core:core:1.8.0")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("org.json:json:20240303")
}
