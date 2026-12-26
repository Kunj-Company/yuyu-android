plugins {
    alias(libs.plugins.yuyu.android.application)
    alias(libs.plugins.yuyu.android.compose)
    alias(libs.plugins.yuyu.hilt)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * Host verified for https App Links (assetlinks.json on the Yuyu server).
 * Override per build: ./gradlew assembleRelease -Pyuyu.appLinkHost=events.example.org
 */
val appLinkHost: String = providers.gradleProperty("yuyu.appLinkHost").getOrElse("yuyu.idliapps.com")

// CI passes the commit count as versionCode and a computed version name
// (docs/RELEASING.md), so published builds always increase.
val yuyuVersionCode: Int = providers.gradleProperty("yuyu.versionCode").map(String::toInt).getOrElse(1)
val yuyuVersionName: String = providers.gradleProperty("yuyu.versionName").getOrElse("0.1.0")

/**
 * Firebase Cloud Messaging settings for push notifications, from Gradle
 * properties (-PYUYU_FIREBASE_PROJECT_ID=… or ~/.gradle/gradle.properties) or
 * environment variables of the same names (CI secrets). They are the values of
 * the Firebase project's Android app for com.twilighty.yuyu; no
 * google-services.json is used. Without all four the app builds and runs
 * without push notifications (see README "Push notifications").
 */
val firebaseSettingNames = listOf(
    "YUYU_FIREBASE_PROJECT_ID",
    "YUYU_FIREBASE_APP_ID",
    "YUYU_FIREBASE_API_KEY",
    "YUYU_FIREBASE_SENDER_ID",
)
val firebaseSettings: Map<String, String> = firebaseSettingNames.associateWith { name ->
    providers.gradleProperty(name).orElse(providers.environmentVariable(name)).getOrElse("").trim()
}.let { settings ->
    val set = settings.filterValues { it.isNotEmpty() }
    when {
        set.isEmpty() -> settings
        set.size < settings.size -> {
            logger.warn(
                "Push notifications are off in this build: set all of ${firebaseSettingNames.joinToString()} " +
                    "(missing ${settings.filterValues { it.isEmpty() }.keys.joinToString()}).",
            )
            settings.mapValues { "" }
        }
        else -> {
            val bad = settings.filterValues { !Regex("^[A-Za-z0-9:._-]{1,200}$").matches(it) }.keys
            require(bad.isEmpty()) { "Unexpected characters in ${bad.joinToString()}: copy the value from the Firebase console." }
            settings
        }
    }
}

fun buildConfigString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/** Bundles the repo's CHANGELOG.md and CONTRIBUTORS.md as app assets for the About screen. */
abstract class BundleAboutFiles : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        sources.files.forEach { it.copyTo(File(out, it.name), overwrite = true) }
    }
}

val bundleAboutFiles = tasks.register<BundleAboutFiles>("bundleAboutFiles") {
    sources.from(rootProject.file("CHANGELOG.md"), rootProject.file("CONTRIBUTORS.md"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bundleAboutFiles, BundleAboutFiles::outputDir)
    }
}

android {
    namespace = "com.twilighty.yuyu"

    defaultConfig {
        applicationId = "com.twilighty.yuyu"
        versionCode = yuyuVersionCode
        versionName = yuyuVersionName
        manifestPlaceholders["yuyuHost"] = appLinkHost
        buildConfigField("String", "FIREBASE_PROJECT_ID", buildConfigString(firebaseSettings.getValue("YUYU_FIREBASE_PROJECT_ID")))
        buildConfigField("String", "FIREBASE_APP_ID", buildConfigString(firebaseSettings.getValue("YUYU_FIREBASE_APP_ID")))
        buildConfigField("String", "FIREBASE_API_KEY", buildConfigString(firebaseSettings.getValue("YUYU_FIREBASE_API_KEY")))
        buildConfigField("String", "FIREBASE_SENDER_ID", buildConfigString(firebaseSettings.getValue("YUYU_FIREBASE_SENDER_ID")))
    }

    signingConfigs {
        // Release signing comes only from the environment (CI secrets). When the
        // variables are absent, release falls back to debug signing so
        // `assembleRelease` still works locally; such builds must not be shipped.
        val keystorePath = System.getenv("YUYU_KEYSTORE_PATH")
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("YUYU_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("YUYU_KEY_ALIAS")
                keyPassword = System.getenv("YUYU_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/LICENSE*", "/META-INF/NOTICE*")
        }
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:data"))
    implementation(project(":feature:auth"))
    implementation(project(":feature:attendee"))
    implementation(project(":feature:checkin"))
    implementation(project(":feature:organiser"))
    implementation(project(":feature:broadcasts"))
    implementation(project(":feature:judging"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.firebase.messaging)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
