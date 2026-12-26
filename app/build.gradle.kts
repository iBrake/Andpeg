import groovy.json.JsonSlurper
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The Play Store version's AdMob IDs, from admob.properties (see the README).
// Without that file it uses Google's sample IDs, which only show test ads.
val adMob = Properties().apply {
    val file = rootProject.file("admob.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "ie.andpeg"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "ie.andpeg"
        minSdk = 29          // Android 10: saving to Movies/ needs no permission
        targetSdk = 36       // Google Play requires 36 for new apps
        versionCode = 1
        versionName = "1.0"
    }

    // Two versions of the same app. Each has its own Footer.kt, in src/github
    // and src/play; everything else is shared.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            isDefault = true
        }
        create("play") {
            dimension = "store"
            resValue("string", "admob_app_id",
                adMob.getProperty("appId", "ca-app-pub-3940256099942544~3347511713"))
            resValue("string", "admob_banner_id",
                adMob.getProperty("bannerId", "ca-app-pub-3940256099942544/9214589741"))
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            // The "libraries" in src/main/jniLibs are really the ffmpeg and
            // ffprobe programs (see Ffmpeg.kt). This makes Android unpack them
            // to real files when the app is installed, so they can be run.
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

/**
 * Google's ad libraries come with the licences of the open source software inside
 * them. This gathers those into one file, for the Play version's licences screen.
 */
abstract class GatherAdLicences : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val libraries: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun gather() {
        val found = sortedMapOf<String, String>(String.CASE_INSENSITIVE_ORDER)
        for (library in libraries) ZipFile(library).use { zip ->
            fun read(name: String) =
                zip.getEntry(name)?.let { entry -> zip.getInputStream(entry).use { it.readBytes() } }
            val texts = read("third_party_licenses.txt") ?: return@use
            val index = read("third_party_licenses.json") ?: return@use
            // The index says which bytes of the text are for which piece.
            @Suppress("UNCHECKED_CAST")
            for ((name, place) in JsonSlurper().parse(index) as Map<String, Map<String, Int>>) {
                val start = place.getValue("start")
                found[name] = String(texts, start, place.getValue("length")).trim()
            }
        }
        check(found.isNotEmpty()) { "No licences found in the ad libraries" }
        val file = assets.file("licences/ads.txt").get().asFile
        file.parentFile.mkdirs()
        file.writeText("Contents:\n\n" + found.keys.joinToString("\n") + "\n\n" +
                found.entries.joinToString("\n\n") { "=== ${it.key} ===\n\n${it.value}" })
    }
}

androidComponents.onVariants(androidComponents.selector().withFlavor("store" to "play")) { variant ->
    val gather = tasks.register<GatherAdLicences>("gather${variant.name.replaceFirstChar(Char::uppercase)}AdLicences") {
        libraries.from(variant.runtimeConfiguration.incoming.artifactView {
            attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "aar")
        }.files)
    }
    variant.sources.assets?.addGeneratedSourceDirectory(gather, GatherAdLicences::assets)
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    // Google's ads, and the consent form that has to come with them. Only in the
    // Play Store version: the GitHub one must never contain these.
    "playImplementation"("com.google.android.libraries.ads.mobile.sdk:ads-mobile-sdk:1.7.0")
    "playImplementation"("com.google.android.ump:user-messaging-platform:4.0.0")

    // Only for the unit tests in src/test.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
