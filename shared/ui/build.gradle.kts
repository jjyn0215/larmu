@file:OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class) // compose.uiTest (runComposeUiTest) is experimental API
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import java.time.Duration
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

// Shared Compose UI (m4-m5-plan §1.6, P10): screens, state, tokens and strings for Android and desktop (M10). iOS screens
// are SwiftUI, so there is no iOS target. Platform features sit behind app.larmu.ui.platform ports.
// -PenableDesktop (default: same as enableAndroid) adds the desktop JVM target; -PenableAndroid=false -PenableDesktop=true
// builds and tests the UI without the Android SDK. Server-only flags leave this module out (settings.gradle.kts).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
val enableDesktop = providers.gradleProperty("enableDesktop").getOrElse(enableAndroid.toString()).toBoolean()
if (enableAndroid) apply(plugin = "com.android.kotlin.multiplatform.library")
// P4 generator: ui-contract/ → LarmuTokens.kt, LarmuStringArgs.kt, LarmuText.kt, LarmuLanguages.kt and Compose MP
// values{,-ko,-<translated>}/strings.xml.
apply(from = rootProject.file("gradle/ui-contract.gradle.kts"))
val uiContract = tasks.named("generateUiContract")
val uiContractKotlin = uiContract.map { layout.buildDirectory.dir("generated/ui-contract/kotlin").get() }
val uiContractResources = uiContract.map { layout.buildDirectory.dir("generated/ui-contract/composeResources").get() }
val uiContractSource = uiContract.map { layout.buildDirectory.dir("generated/ui-contract/source").get() }
// Compose MP reads one resources directory per source set: the generated strings plus the checked-in files under
// src/commonMain/composeResources (font/PretendardVariable.ttf, files/licenses/Pretendard-OFL.txt).
val commonResources = layout.buildDirectory.dir("generated/composeResources/commonMain")
val syncComposeResources by tasks.registering(Sync::class) {
    from(uiContractResources)
    from("src/commonMain/composeResources")
    into(commonResources)
}

kotlin {
    jvmToolchain(17)
    if (enableAndroid) extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") {
        namespace = "app.larmu.ui"; compileSdk = 37; minSdk = 29
        // Compose MP resources reach the APK as Android assets only with KMP Android resources enabled.
        androidResources { enable = true }
    }
    if (enableDesktop) jvm("desktop")
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain {
            kotlin.srcDir(uiContractKotlin)
            dependencies {
                api(project(":shared"))
                implementation(compose.runtime); implementation(compose.foundation); implementation(compose.components.resources)
                implementation(libs.compose.material.ripple)
                // A1 state holders: ViewModel per screen entry, lifecycle effects (same 2.9.6 line Compose MP 1.9.3 uses)
                implementation(libs.jb.lifecycle.viewmodel.compose); implementation(libs.jb.lifecycle.runtime.compose)
                implementation(libs.jb.lifecycle.viewmodel.savedstate); implementation(libs.jb.savedstate.compose)
            }
        }
        // Predictive back (PredictiveBackHandler) and edge-to-edge (enableEdgeToEdge): androidx.activity, Android only.
        if (enableAndroid) getByName("androidMain").dependencies { implementation(libs.activity.compose) }
        if (enableDesktop) getByName("desktopTest").dependencies {
            implementation(kotlin("test")); implementation(compose.uiTest); implementation(compose.desktop.currentOs)
            implementation(libs.coroutines.test) // Dispatchers.setMain: lifecycle-aware collection runs on Main
        }
    }
}
compose.resources {
    packageOfResClass = "app.larmu.ui.resources"
    // M10 L5: the desktop app's own texts (test alarm, notifications, tray) are contract strings too, read outside the screens.
    publicResClass = true
    generateResClass = always
    customDirectory("commonMain", syncComposeResources.map { commonResources.get() })
}
if (enableDesktop) tasks.named<Test>("desktopTest") {
    // The strings.json, languages.json and l10n/ snapshot the generator used, not the live files: another agent editing
    // ui-contract between generation and test must not fail the round trip (P5 review).
    inputs.dir(uiContractSource).withPropertyName("uiContractSource")
    val source = layout.buildDirectory.dir("generated/ui-contract/source").get().asFile
    systemProperty("larmu.uiContractStrings", source.resolve("strings.json").absolutePath)
    systemProperty("larmu.uiContractSource", source.absolutePath)
    // The language resolution cases Kotlin and the web both run (ui-contract/i18n/resolve-cases.json).
    val cases = rootProject.file("ui-contract/i18n/resolve-cases.json")
    inputs.file(cases).withPropertyName("resolveCases")
    systemProperty("larmu.resolveCases", cases.absolutePath)
    val pseudoCases = rootProject.file("ui-contract/i18n/pseudo-cases.json")
    inputs.file(pseudoCases).withPropertyName("pseudoCases")
    systemProperty("larmu.pseudoCases", pseudoCases.absolutePath)
    // The operator's address the site publishes: the app's contact link must be the same (LarmuLinksTest).
    val operator = rootProject.file("web/src/operator.json")
    inputs.file(operator).withPropertyName("operatorJson")
    systemProperty("larmu.operatorJson", operator.absolutePath)
    // Language sheets (LanguageSheets): PNGs for review only when asked; the cut checks run either way.
    System.getenv("LARMU_SHEETS")?.let { environment("LARMU_SHEETS", it) }
    System.getenv("LARMU_SHEET_LANGS")?.let { environment("LARMU_SHEET_LANGS", it) }
    systemProperty("java.awt.headless", "true")
    // CI shards (.github/workflows/ci.yaml): -Plarmu.testExclude=<pattern>,… leaves out what the other shards run with --tests.
    providers.gradleProperty("larmu.testExclude").orNull?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
        ?.forEach { filter.excludeTestsMatching(it) }
    maxHeapSize = "1g"
    // A deadlock must not hold the shared build lock (2026-11-30: 39 minutes). The whole suite takes about 10 minutes;
    // each test also has its own 5-minute limit (TestUi.kt hangGuard).
    timeout.set(Duration.ofMinutes(30))
}

// AGENTS.md boundary for shared/ui: project dependencies only :shared, :shared:storage, :shared:client, and android.* /
// androidx.activity only in Android source sets (androidMain, androidHostTest, androidDeviceTest). Runs before every
// Kotlin compilation of this module and with check.
val checkUiBoundary by tasks.registering {
    val sources = fileTree("src") { include("**/*.kt"); exclude("android*/**") }
    inputs.files(sources).withPropertyName("nonAndroidSources")
    val projectDependencies = provider { configurations.flatMap { c -> c.dependencies.withType<ProjectDependency>().map { it.path } }.toSortedSet().toList() }
    inputs.property("projectDependencies", projectDependencies)
    val moduleDir = projectDir // captured at configuration time: doLast must not reach Task.project (configuration cache)
    doLast {
        val allowed = setOf(":shared", ":shared:storage", ":shared:client")
        val extra = projectDependencies.get().filter { it !in allowed }
        check(extra.isEmpty()) { ":shared:ui may depend only on $allowed, found $extra" }
        val androidImport = Regex("""^\s*import\s+(android|androidx\.activity)\.""")
        val androidQualified = Regex("""(?<![\w.])(android\.[a-z]+\.[A-Z]|androidx\.activity\.)""")
        val offenders = sources.files.sorted().flatMap { file ->
            file.readLines().withIndex().filter { (_, line) ->
                val code = line.trimStart()
                androidImport.containsMatchIn(line) || (!code.startsWith("//") && !code.startsWith("*") && androidQualified.containsMatchIn(line))
            }.map { (i, _) -> "${file.relativeTo(moduleDir)}:${i + 1}" }
        }
        check(offenders.isEmpty()) { "android.*/androidx.activity outside Android source sets of :shared:ui: $offenders" }
        logger.lifecycle("checkUiBoundary: project deps ${projectDependencies.get()}, ${sources.files.size} non-Android sources clean")
    }
}
tasks.withType<KotlinCompilationTask<*>>().configureEach { dependsOn(checkUiBoundary) }
tasks.named("check") { dependsOn(checkUiBoundary) }
