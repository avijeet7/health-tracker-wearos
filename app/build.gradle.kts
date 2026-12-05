import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Backend URL baked into the build. Order: -PserverUrl=... > local.properties `serverUrl` > default:
// debug builds talk to the emulator host (10.0.2.2 is this PC as seen from the emulator), release
// builds to production.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val serverUrlOverride = (findProperty("serverUrl") as String?) ?: localProps.getProperty("serverUrl")
val debugServerUrl = serverUrlOverride ?: "http://10.0.2.2:8080"
val releaseServerUrl = serverUrlOverride ?: "https://209-38-126-154.sslip.io"

// Release signing: the upload keystore never lives in the repo. Point to it with key.properties in the
// project root (git-ignored) or HT_KEY_PROPERTIES=<path to a key.properties>:
//   storeFile=G:/Projects/health-tracker/.secrets/upload-keystore.jks
//   storePassword=...  keyAlias=upload  keyPassword=...
// The phone app (health-tracker-app) uses the same upload key: both share one Play listing.
// Without it, release builds are signed with the debug key (fine for local testing, not for Play).
val keyProps = Properties().apply {
    val f = System.getenv("HT_KEY_PROPERTIES")?.let { file(it) } ?: rootProject.file("key.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.avijeet.healthtracker"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.avijeet.healthtracker"
        minSdk = 30 // Wear OS 3+
        targetSdk = 36 // Wear OS 6
        // Version codes are shared with the phone app in one Play listing: the watch uses 1-100,
        // the phone 101+.
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        if (keyProps.getProperty("storeFile") != null) {
            create("upload") {
                storeFile = file(keyProps.getProperty("storeFile"))
                storePassword = keyProps.getProperty("storePassword")
                keyAlias = keyProps.getProperty("keyAlias")
                keyPassword = keyProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "SERVER_URL", "\"$debugServerUrl\"")
        }
        release {
            buildConfigField("String", "SERVER_URL", "\"$releaseServerUrl\"")
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.health.services.client)
    implementation(libs.androidx.concurrent.futures.ktx)
    implementation(libs.guava)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
}
