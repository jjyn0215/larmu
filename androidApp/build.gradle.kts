import com.android.build.api.artifact.SingleArtifact
import groovy.json.JsonSlurper
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.aboutlibraries)
}
android {
    namespace = "app.larmu"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.larmu"; minSdk = 29; targetSdk = 37; versionCode = 7; versionName = "0.2.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true; resValues = true }
    // I1: where the API is and how sign-in gets its token. Release: the production origin and real Google sign-in only.
    // Debug: -PlarmuApiBaseUrl=http://<dev host>:8080/api/v1 (cleartext allowed only here, a Tailscale/LAN dev server), and
    // -PlarmuDevAuth=true for a server with AUTH_VERIFIER=dev-insecure (a `dev:<id>` token instead of Google, never in release).
    // The Google web client ID and the Firebase API key come from the gitignored google-services.json of the variant (P3).
    defaultConfig {
        buildConfigField("String", "API_BASE_URL", "\"https://larmu.app/api/v1\"")
        buildConfigField("boolean", "ALLOW_CLEARTEXT", "false")
        buildConfigField("boolean", "DEV_AUTH", "false")
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // Release signing (A안 2026-12-01: release APKs handed out directly). The key stays outside the repository: a properties
    // file (storeFile, storePassword, keyAlias, keyPassword) at -PlarmuKeystore, default ~/.larmu-secrets/keystore.properties.
    // Without it the release APK is built unsigned, as before; with it, apksigner shows the release certificate (docs/adr/0027-android-release-apk.md).
    val releaseKey = releaseKeystore(providers.gradleProperty("larmuKeystore").getOrElse("~/.larmu-secrets/keystore.properties"))
    if (releaseKey != null) signingConfigs.create("release") {
        storeFile = releaseKey.storeFile; storePassword = releaseKey.storePassword
        keyAlias = releaseKey.keyAlias; keyPassword = releaseKey.keyPassword
    }
    buildTypes {
        release {
            // R8 stays off for now: no keep rules yet for Firebase, ktor, kotlinx.serialization, SQLDelight and Compose MP
            // resources, and the APK handed out must behave like the one tested. Shrinking is a later step with its own checks.
            isMinifyEnabled = false; isShrinkResources = false; isDebuggable = false
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            // Its device rows say so in a debug build's 기기 screen (the same phone often has the release too, 2026-12-02).
            versionNameSuffix = "-debug"
            buildConfigField("String", "API_BASE_URL", "\"${providers.gradleProperty("larmuApiBaseUrl").getOrElse("http://10.0.2.2:8080/api/v1")}\"")
            buildConfigField("boolean", "ALLOW_CLEARTEXT", "true")
            buildConfigField("boolean", "DEV_AUTH", providers.gradleProperty("larmuDevAuth").getOrElse("false"))
        }
    }
    // -PlarmuFirebase=false (debug): built without the variant's google-services.json — no FCM and no Google sign-in, for a
    // local development server with -PlarmuDevAuth=true that must not touch the production Firebase project (2026-10-29).
    val withFirebase = providers.gradleProperty("larmuFirebase").getOrElse("true").toBoolean()
    buildTypes.forEach { type ->
        val firebase = if (withFirebase || type.name != "debug") googleServices(file("src/${type.name}/google-services.json"), "app.larmu" + (type.applicationIdSuffix ?: ""))
            else FirebaseConfig()
        if (type.name == "release" && firebase.webClientId.isEmpty()) {
            logger.warn("larmu: no app.larmu entry in src/release/google-services.json, the release APK has no Google sign-in and no FCM")
        }
        type.buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"${firebase.webClientId}\"")
        type.buildConfigField("String", "FIREBASE_API_KEY", "\"${firebase.apiKey}\"")
        // I2: the resources the google-services plugin would make, so FirebaseInitProvider sets up FCM (no plugin, no Analytics).
        // Without a google-services.json there are none and FCM stays off.
        if (firebase.appId.isNotEmpty()) {
            type.resValue("string", "google_app_id", firebase.appId)
            type.resValue("string", "google_api_key", firebase.apiKey)
            type.resValue("string", "gcm_defaultSenderId", firebase.projectNumber)
            type.resValue("string", "project_id", firebase.projectId)
        }
    }
    // Compose MP resources reach the APK twice: as assets (read by the app: strings/bytes assets first, fonts assets only,
    // components-resources-android 1.9.3 DefaultAndroidResourceReader/FontResources) and as Java resources (only the
    // class-loader fallback when an asset is missing, e.g. host tests). Keep the assets, drop the Java copy (P5).
    packaging { resources { excludes += "composeResources/**" } }
    // Pretendard (6.7 MB) stays uncompressed so the asset can be mapped instead of inflated into memory for each weight
    // the first time it is used (P5 review M1): APK/installed size +3.6 MB, download size about the same (store compresses).
    androidResources { noCompress += "ttf" }
    // Robolectric needs merged resources/manifest; one test JVM at a time (AGENTS.md: sequential, memory-bound).
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxHeapSize = "1536m"; it.maxParallelForks = 1 } } }
    // M0 spike only: overlay src/scheduleExact to swap USE_EXACT_ALARM for a revocable SCHEDULE_EXACT_ALARM.
    if (providers.gradleProperty("spikeSchedulePermission").getOrElse("false").toBoolean()) {
        flavorDimensions += "exactPermission"
        productFlavors { create("scheduleExact") { dimension = "exactPermission"; applicationIdSuffix = ".schedule" } }
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":shared")); implementation(project(":shared:storage")); implementation(project(":shared:client")); implementation(project(":shared:ui"))
    implementation(project(":shared:engine")) // M10 L1: EngineCore, engine ports and the server contract, shared with the desktop app
    implementation(project(":shared:appcore")) // M10 L5: the engine state as the shared screens show it, shared with the desktop app
    implementation(compose.material3); implementation(libs.activity.compose)
    implementation(libs.sqldelight.android.driver)
    implementation(libs.work.runtime)
    implementation(libs.coroutines)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.androidx.credentials); implementation(libs.androidx.credentials.play); implementation(libs.googleid)
    implementation(libs.androidx.fragment) // over the 1.2.5 play-services-auth brings (ActivityResult API, lintVitalRelease)
    implementation(libs.firebase.messaging) // I2: FCM only (FID registration); no Analytics, no google-services plugin
    // M10 Q2 PC sign-in (U15): the camera and on-device QR decoding, no Google Play services (J2 Pro has none).
    implementation(libs.androidx.camera.camera2); implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view) {
        // PreviewView only: CameraController's video API (camera-video) and the full Guava it brings are never loaded (~3,600 classes;
        // release has no R8 yet). camera-core's ListenableFuture comes from com.google.guava:listenablefuture as before.
        exclude(group = "androidx.camera", module = "camera-video")
        exclude(group = "com.google.guava", module = "guava")
    }
    implementation(libs.zxing.core)
    testImplementation(kotlin("test")); testImplementation(kotlin("test-junit")); testImplementation(libs.junit)
    testImplementation(libs.sqldelight.sqlite.driver); testImplementation(libs.ktor.client.mock)
    testImplementation(libs.robolectric); testImplementation(libs.androidx.test.core); testImplementation(libs.work.testing)
    androidTestImplementation(kotlin("test")); androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.androidx.test.runner); androidTestImplementation(libs.androidx.test.ext.junit)
}

/** The release key read from a keystore.properties outside the repository; its values are never logged. */
class ReleaseKey(val storeFile: File, val storePassword: String, val keyAlias: String, val keyPassword: String)

fun releaseKeystore(path: String): ReleaseKey? {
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

/**
 * The web OAuth client ID (client_type 3, Credential Manager's serverClientId) and the Firebase API key for [pkg] from a
 * google-services.json; empty when the file or the entry is missing (a release built without it has no Google sign-in).
 */
/** What sign-in (I1) and FCM (I2) take from a variant's google-services.json; empty strings when it is not there. */
data class FirebaseConfig(val webClientId: String = "", val apiKey: String = "", val appId: String = "", val projectNumber: String = "", val projectId: String = "")

fun googleServices(json: File, pkg: String): FirebaseConfig {
    if (!json.isFile) return FirebaseConfig()
    @Suppress("UNCHECKED_CAST")
    val root = JsonSlurper().parse(json) as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    val project = root["project_info"] as? Map<String, Any?> ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    val client = (root["client"] as List<Map<String, Any?>>).firstOrNull {
        ((it["client_info"] as Map<String, Any?>)["android_client_info"] as Map<String, Any?>)["package_name"] == pkg
    } ?: return FirebaseConfig()
    @Suppress("UNCHECKED_CAST")
    val web = (client["oauth_client"] as? List<Map<String, Any?>>).orEmpty().firstOrNull { (it["client_type"] as? Number)?.toInt() == 3 }?.get("client_id") as? String
    @Suppress("UNCHECKED_CAST")
    val key = (client["api_key"] as? List<Map<String, Any?>>).orEmpty().firstOrNull()?.get("current_key") as? String
    @Suppress("UNCHECKED_CAST")
    val appId = (client["client_info"] as Map<String, Any?>)["mobilesdk_app_id"] as? String
    return FirebaseConfig(web ?: "", key ?: "", appId ?: "", project["project_number"]?.toString() ?: "", project["project_id"]?.toString() ?: "")
}

/**
 * 설정 > 정보 > 오픈소스 라이선스 (docs/sound-plan.md 1.3): the libraries the release APK ships, exported from its runtime
 * classpath into shared/ui's resources and committed (`./gradlew :androidApp:exportLibraryDefinitions` after a dependency
 * change, on its own: it writes into shared/ui resources). Offline: names, versions and licenses from the POMs, no network. The alarm sounds' credits come from
 * the shared AlarmSound table, not from here.
 */
aboutLibraries {
    offlineMode = true
    export {
        outputFile = rootProject.file("shared/ui/src/commonMain/composeResources/files/aboutlibraries.json")
        variant = "release"
        excludeFields.addAll("developers", "funding", "description", "organization", "scm")
        prettyPrint = true
    }
}

/**
 * The bundled alarm sounds (docs/sound-plan.md): ui-contract/sound/<id>.ogg (the Vorbis copy, about 1.4 MB for all; the WAV only
 * when a sound has no OGG) copied as res/raw/<id> into a generated res directory, so what tools/sound/prep.py writes is the only
 * copy (no hand-kept duplicate in src/main/res). One file per id: res/raw takes the name without its extension.
 */
abstract class CopyLarmuSounds : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val from: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        val raw = outputDir.get().dir("raw").asFile
        raw.deleteRecursively()
        raw.mkdirs()
        val sounds = from.get().asFile.listFiles { f -> f.extension == "wav" || f.extension == "ogg" }.orEmpty()
            .groupBy { it.nameWithoutExtension }.values.map { same -> same.firstOrNull { it.extension == "ogg" } ?: same.first() }
        check(sounds.isNotEmpty()) { "no sounds in ${from.get()}" }
        sounds.forEach { it.copyTo(File(raw, it.name), overwrite = true) }
    }
}

val copyLarmuSounds = tasks.register<CopyLarmuSounds>("copyLarmuSounds") {
    from.set(rootProject.layout.projectDirectory.dir("ui-contract/sound"))
    outputDir.set(layout.buildDirectory.dir("generated/larmuSound/res"))
}

androidComponents {
    onVariants { variant -> variant.sources.res?.addGeneratedSourceDirectory(copyLarmuSounds, CopyLarmuSounds::outputDir) }
}

// Boundary check on each variant's own APK: the test-only conformance runner must never be packaged, while the shared
// domain must be (proves the scan reads real dex type descriptors) and so must the P9 API client the app sends with.
// Debug-only tools (spike, probe, P5 catalog) never reach release. Runs after every assemble<Variant>.
// The shipped languages' Compose string directories (ui-contract/i18n/languages.json, docs/i18n-plan.md 2.1): each must be
// packaged, and no other language's (a draft would show to everyone whose system language it is).
@Suppress("UNCHECKED_CAST")
val contractLanguages = JsonSlurper().parse(rootProject.file("ui-contract/i18n/languages.json")) as List<Map<String, Any?>>
val languageDirs = contractLanguages.associate { l -> l["id"] as String to (l["compose"] as List<*>).map { if (it == "") "values" else "values-$it" } }
val shippedDirs = contractLanguages.filter { it["status"] == "shipped" }.flatMap { languageDirs.getValue(it["id"] as String) }
val draftsBuilt = providers.gradleProperty("larmu.i18n.drafts").map { it.toBoolean() }.getOrElse(false)
val staleAllowed = contractLanguages.filter { it["allowStale"] == true }.map { it["id"] as String }

androidComponents {
    onVariants { variant ->
        val debug = variant.buildType == "debug"
        val apkDir = variant.artifacts.get(SingleArtifact.APK)
        val loader = variant.artifacts.getBuiltArtifactsLoader()
        val suffix = variant.name.replaceFirstChar { it.uppercase() }
        // Play P1 and D1 (docs/play): no biometric permissions from libraries, and FCM never starts on its own before sign-in.
        // Read from the variant's merged manifest (what both its APK and its bundle are packaged from) as XML, so neither the
        // attribute order nor the formatting matters. Runs after assemble<Variant> and bundle<Variant> (the AAB Play gets).
        val mergedManifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        val manifestCheck = tasks.register("check${suffix}PlayManifest") {
            inputs.file(mergedManifest)
            doLast {
                val android = "http://schemas.android.com/apk/res/android"
                val xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                    .newDocumentBuilder().parse(mergedManifest.get().asFile)
                fun elements(tag: String) = xml.getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as org.w3c.dom.Element } }
                val permissions = (elements("uses-permission") + elements("uses-permission-sdk-23")).map { it.getAttributeNS(android, "name") }
                val unwanted = listOf("android.permission.USE_BIOMETRIC", "android.permission.USE_FINGERPRINT").filter { it in permissions }
                check(unwanted.isEmpty()) { "merged manifest of ${variant.name}: unused permissions $unwanted are back (tools:node=\"remove\" in the main manifest)" }
                val autoInit = elements("meta-data").filter { it.getAttributeNS(android, "name") == "firebase_messaging_auto_init_enabled" }.map { it.getAttributeNS(android, "value") }
                check(autoInit == listOf("false")) { "merged manifest of ${variant.name}: FCM auto-init must be off once (registered only once signed in), found $autoInit" }
                logger.lifecycle("check${suffix}PlayManifest: no biometric permissions, FCM auto-init off")
            }
        }
        tasks.matching { it.name == "assemble$suffix" || it.name == "bundle$suffix" }.configureEach { finalizedBy(manifestCheck) }
        val check = tasks.register("check${suffix}ApkBoundary") {
            inputs.dir(apkDir)
            doLast {
                val apks = requireNotNull(loader.load(apkDir.get())) { "no APK metadata" }.elements.map { File(it.outputFile) }
                check(apks.isNotEmpty()) { "no APK for ${variant.name}" }
                apks.forEach { apk ->
                    val dex = ZipFile(apk).use { zip ->
                        zip.entries().asSequence().filter { Regex("classes\\d*\\.dex").matches(it.name) }
                            .joinToString("") { zip.getInputStream(it).readBytes().toString(Charsets.ISO_8859_1) }
                    }
                    check("Lapp/larmu/shared/domain/OccurrenceId;" in dex) { "${apk.name}: shared domain missing, scan is not reading dex" }
                    check("Lapp/larmu/shared/conformance/" !in dex) { "${apk.name}: test-only conformance runner packaged" }
                    check("Lapp/larmu/client/OutboxSender;" in dex) { "${apk.name}: API client (:shared:client) missing" }
                    // M10 L1: the engine is :shared:engine's, packaged with the app.
                    check("Lapp/larmu/engine/EngineCore;" in dex) { "${apk.name}: ringing engine (:shared:engine) missing" }
                    // Shared UI (P10): common ports and generated contract code are packaged, desktop-only code and Skia are not.
                    check("Lapp/larmu/ui/platform/PlatformPorts;" in dex && "Lapp/larmu/ui/contract/LarmuTokens;" in dex) { "${apk.name}: shared UI missing" }
                    check("Lapp/larmu/ui/platform/PreviewPorts;" !in dex) { "${apk.name}: desktop-only preview ports packaged" }
                    // M10 review 1: the shared UI's desktopMain (desktop locale, glass, back) stays out; the app layer both apps
                    // share (:shared:appcore: engine → screen models, server ports) is packaged.
                    val desktopOnly = listOf("DesktopLocaleFormat", "DesktopGlassCapability", "DesktopBackPort").filter { "Lapp/larmu/ui/platform/$it;" in dex }
                    check(desktopOnly.isEmpty()) { "${apk.name}: shared UI desktopMain code packaged: $desktopOnly" }
                    check("Lapp/larmu/net/AccountDevicesPort;" in dex && "Lapp/larmu/ui/EngineParticipationPort;" in dex) { "${apk.name}: app layer (:shared:appcore) missing" }
                    check("Lorg/jetbrains/skiko/" !in dex) { "${apk.name}: desktop Skia runtime packaged" }
                    val catalog = "Lapp/larmu/catalog/ComponentCatalogActivity;" in dex
                    val diagnostics = "Lapp/larmu/diagnostics/EngineDiagnosticsActivity;" in dex
                    check(catalog == debug && diagnostics == debug && ("Lapp/larmu/spike/" in dex) == debug) {
                        "${apk.name}: debug tools (catalog, M2 diagnostics, spike) must be in debug only, found catalog=$catalog diagnostics=$diagnostics"
                    }
                    check("Lapp/larmu/ui/app/LarmuApp" in dex) { "${apk.name}: the shared app shell (A1) is missing" }
                    // I1 review L7: the dev server's `dev:` tokens are a debug-only way in.
                    check(("Lapp/larmu/net/DevIdTokens;" in dex) == debug) { "${apk.name}: dev sign-in tokens must be in debug only" }
                    val entries = ZipFile(apk).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
                    val res = "assets/composeResources/app.larmu.ui.resources/"
                    val strings = entries.filter { it.startsWith(res) && "strings" in it }
                    val packagedDirs = strings.map { it.removePrefix(res).substringBefore('/') }.toSet()
                    check(packagedDirs.containsAll(shippedDirs)) { "${apk.name}: ui-contract strings of shipped languages ($shippedDirs) not all packaged: $strings" }
                    val unshipped = packagedDirs - shippedDirs.toSet()
                    // Drafts only in a debug APK built with -Plarmu.i18n.drafts=true; a release never has them, nor allowStale.
                    check((debug && draftsBuilt) || unshipped.isEmpty()) { "${apk.name}: strings of unshipped languages packaged: $unshipped" }
                    check(debug || staleAllowed.isEmpty()) { "${apk.name}: languages.json allowStale on $staleAllowed in a release" }
                    check("${res}font/PretendardVariable.ttf" in entries && "${res}files/licenses/Pretendard-OFL.txt" in entries) { "${apk.name}: Pretendard font or its OFL notice missing" }
                    val font = ZipFile(apk).use { zip -> zip.getEntry("${res}font/PretendardVariable.ttf").method }
                    check(font == ZipEntry.STORED) { "${apk.name}: Pretendard is compressed (method $font), it must be stored so it can be mapped" }
                    val javaCopies = entries.filter { it.startsWith("composeResources/") }
                    check(javaCopies.isEmpty()) { "${apk.name}: Compose resources also packaged as Java resources: ${javaCopies.take(5)}" }
                    logger.lifecycle("check${suffix}ApkBoundary ${apk.name}: shared domain, engine, app layer, API client and UI present, conformance and desktop code absent, " +
                        "${strings.size} contract string tables, font (stored) + OFL as assets only, debug tools ${if (debug) "present" else "absent"}")
                }
            }
        }
        tasks.matching { it.name == "assemble$suffix" }.configureEach { finalizedBy(check) }
        // The bundle Play gets (bundle<Variant>): the same language rule on its base module — the shipped languages' contract
        // strings, nothing else in a release, no allowStale (i18n S2 review).
        val bundleFile = variant.artifacts.get(SingleArtifact.BUNDLE)
        val bundleCheck = tasks.register("check${suffix}BundleLanguages") {
            inputs.file(bundleFile)
            doLast {
                val aab = bundleFile.get().asFile
                val entries = ZipFile(aab).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
                val res = "base/assets/composeResources/app.larmu.ui.resources/"
                val dirs = entries.filter { it.startsWith(res) && "strings" in it }.map { it.removePrefix(res).substringBefore('/') }.toSet()
                check(dirs.containsAll(shippedDirs)) { "${aab.name}: ui-contract strings of shipped languages ($shippedDirs) not all in the bundle: $dirs" }
                val unshipped = dirs - shippedDirs.toSet()
                check((debug && draftsBuilt) || unshipped.isEmpty()) { "${aab.name}: strings of unshipped languages in the bundle: $unshipped" }
                check(debug || staleAllowed.isEmpty()) { "${aab.name}: languages.json allowStale on $staleAllowed in a release" }
                logger.lifecycle("check${suffix}BundleLanguages ${aab.name}: contract strings $dirs")
            }
        }
        tasks.matching { it.name == "bundle$suffix" }.configureEach { finalizedBy(bundleCheck) }
    }
}
