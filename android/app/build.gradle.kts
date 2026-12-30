import groovy.json.JsonSlurper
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
val baseApplicationId = if (next) "app.larmu.next" else "app.larmu"

// Where a build signs in (ADR 0043). -PlarmuApiBaseUrl: the server's /api/v1 — a debug build defaults to the emulator's host
// (10.0.2.2:8080), a release build has none unless given (no sign-in: the new app reaches the production server only after the
// device checks). -PlarmuDevAuth=true: a debug build signs in with `dev:<subject>` tokens (a dev-insecure server only; never a
// release build). -PlarmuFirebase=true: Google sign-in from src/<buildType>/google-services.json (gitignored, never printed).
val apiBaseUrl = providers.gradleProperty("larmuApiBaseUrl").orNull
val devAuth = providers.gradleProperty("larmuDevAuth").map { it.toBoolean() }.getOrElse(false)
val firebase = providers.gradleProperty("larmuFirebase").map { it.toBoolean() }.getOrElse(false)

android {
    namespace = "app.larmu"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
    }

    defaultConfig {
        // The old app's package and the same release key (ADR 0027): the new app installs over it as an update.
        applicationId = baseApplicationId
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
            account(apiBaseUrl.orEmpty(), devAuth = false, google = googleConfig("release", baseApplicationId))
        }
        debug {
            // The default debug key; the same suffix as the old app's debug build.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            account(apiBaseUrl ?: "http://10.0.2.2:8080/api/v1", devAuth, googleConfig("debug", "$baseApplicationId.debug"))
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
    implementation(project(":feature:account"))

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

fun com.android.build.api.dsl.ApplicationBuildType.account(baseUrl: String, devAuth: Boolean, google: Pair<String, String>) {
    buildConfigField("String", "API_BASE_URL", "\"$baseUrl\"")
    buildConfigField("boolean", "DEV_AUTH", devAuth.toString())
    buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${google.first}\"")
    buildConfigField("String", "GOOGLE_API_KEY", "\"${google.second}\"")
}

/**
 * With -PlarmuFirebase=true: the web OAuth client (client_type 3, what Credential Manager asks the Google ID token for) and
 * the API key of [applicationId]'s client in src/[buildType]/google-services.json. Its values are never logged; a file without
 * that client fails the build, a missing file is warned about. Without the flag or the file: empty (no Google sign-in).
 */
fun googleConfig(buildType: String, applicationId: String): Pair<String, String> {
    if (!firebase) return "" to ""
    val file = file("src/$buildType/google-services.json")
    if (!file.isFile) {
        logger.warn("larmu: -PlarmuFirebase=true but no $file (gitignored; android/README.md): no Google sign-in in $buildType")
        return "" to ""
    }
    @Suppress("UNCHECKED_CAST")
    val clients = (JsonSlurper().parse(file) as Map<String, Any?>)["client"] as? List<Map<String, Any?>> ?: emptyList()
    val client = clients.firstOrNull { c ->
        val info = (c["client_info"] as? Map<*, *>)?.get("android_client_info") as? Map<*, *>
        info?.get("package_name") == applicationId
    } ?: error("$file has no client for $applicationId")
    val web = clients.asSequence()
        .flatMap { (it["oauth_client"] as? List<Map<String, Any?>>).orEmpty() }
        .firstOrNull { it["client_type"]?.toString() == "3" }?.get("client_id") as? String
    val key = ((client["api_key"] as? List<Map<String, Any?>>)?.firstOrNull())?.get("current_key") as? String
    check(!web.isNullOrEmpty() && !key.isNullOrEmpty()) { "$file: no web OAuth client or API key for $applicationId" }
    return web to key
}
