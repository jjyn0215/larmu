import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// -PlarmuNext=true: app.larmu.next(.debug), to keep the old app (0.2.x, app.larmu and app.larmu.debug) next to this one on a
// device while the features catch up (native-migration-plan 2.2). Without it this is the old app's identity: a debug build
// signed with the same debug key replaces an installed old debug app (its local data is not imported before R5).
val next = providers.gradleProperty("larmuNext").map { it.toBoolean() }.getOrElse(false)

android {
    namespace = "app.larmu"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
    }

    defaultConfig {
        // The old app's package and the same release key (ADR 0027): the new app installs over it as an update.
        applicationId = if (next) "app.larmu.next" else "app.larmu"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // D10: 0.3.0 = 100, above every old 0.2.x (0.2.4 = 8) with 9~99 left for urgent old-app fixes.
        versionCode = 100
        versionName = "0.3.0"
    }

    // Release signing (ADR 0027): the key stays outside the repository, a properties file (storeFile, storePassword, keyAlias,
    // keyPassword) at -PlarmuKeystore, default ~/.larmu-secrets/keystore.properties. Without it the release APK is unsigned.
    val releaseKey = releaseKey(providers.gradleProperty("larmuKeystore").getOrElse("~/.larmu-secrets/keystore.properties"))
    if (releaseKey != null) {
        signingConfigs.create("release") {
            storeFile = releaseKey.storeFile
            storePassword = releaseKey.storePassword
            keyAlias = releaseKey.keyAlias
            keyPassword = releaseKey.keyPassword
        }
    }

    buildTypes {
        release {
            // ADR 0027: no R8 (no verified keep rules; the APK handed out is the one tested), not debuggable.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // The default debug key; the same suffix as the old app's debug build.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // Robolectric reads the merged resources and manifest; one test JVM at a time (the shared LXC is memory-bound).
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1536m"
                it.maxParallelForks = 1
            }
        }
    }
}

dependencies {
    implementation(project(":core:logic"))
    implementation(project(":core:data"))
    implementation(project(":core:alarm"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:today"))
    implementation(project(":feature:edit"))
    implementation(project(":feature:ringing"))
    implementation(project(":feature:readiness"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.work) // LarmuApp's WorkManager configuration (HiltWorkerFactory)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.hilt.android.testing)
    testImplementation(libs.androidx.room.runtime) // an in-memory ledger for the ringing flow test
    kspTest(libs.hilt.compiler)
    testImplementation(libs.androidx.work.testing)
}

/** The release key from a properties file outside the repository; its values are never logged. */
class ReleaseKey(val storeFile: File, val storePassword: String, val keyAlias: String, val keyPassword: String)

fun releaseKey(path: String): ReleaseKey? {
    val file = File(if (path.startsWith("~/")) System.getProperty("user.home") + path.substring(1) else path)
    if (!file.isFile) {
        logger.warn("larmu: no release keystore properties at $file, the release APK is unsigned")
        return null
    }
    val props = Properties().apply { file.inputStream().use { load(it) } }
    val missing = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").filter { props.getProperty(it).isNullOrEmpty() }
    check(missing.isEmpty()) { "$file: missing $missing" }
    val store = File(props.getProperty("storeFile")).let { if (it.isAbsolute) it else File(file.parentFile, it.path) }
    check(store.isFile) { "$file: storeFile does not exist" }
    return ReleaseKey(store, props.getProperty("storePassword"), props.getProperty("keyAlias"), props.getProperty("keyPassword"))
}
