@file:OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class) // compose.uiTest (runComposeUiTest) is experimental API
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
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
// P4 generator: ui-contract/ → LarmuTokens.kt, LarmuStringArgs.kt and Compose MP values{,-ko}/strings.xml.
apply(from = rootProject.file("gradle/ui-contract.gradle.kts"))
val uiContract = tasks.named("generateUiContract")
val uiContractKotlin = uiContract.map { layout.buildDirectory.dir("generated/ui-contract/kotlin").get() }
val uiContractResources = uiContract.map { layout.buildDirectory.dir("generated/ui-contract/composeResources").get() }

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
            }
        }
        if (enableDesktop) getByName("desktopTest").dependencies {
            implementation(kotlin("test")); implementation(compose.uiTest); implementation(compose.desktop.currentOs)
        }
    }
}
compose.resources {
    packageOfResClass = "app.larmu.ui.resources"
    generateResClass = always
    customDirectory("commonMain", uiContractResources)
}
if (enableDesktop) tasks.named<Test>("desktopTest") {
    val contract = rootProject.layout.projectDirectory.dir("ui-contract")
    inputs.dir(contract).withPropertyName("uiContract")
    systemProperty("larmu.uiContract", contract.asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
    maxHeapSize = "1g"
}

// AGENTS.md boundary for shared/ui: project dependencies only :shared, :shared:storage, :shared:client, and android.* /
// androidx.activity only in Android source sets (androidMain, androidHostTest, androidDeviceTest). Runs before every
// Kotlin compilation of this module and with check.
val checkUiBoundary by tasks.registering {
    val sources = fileTree("src") { include("**/*.kt"); exclude("android*/**") }
    inputs.files(sources).withPropertyName("nonAndroidSources")
    val projectDependencies = provider { configurations.flatMap { c -> c.dependencies.withType<ProjectDependency>().map { it.path } }.toSortedSet().toList() }
    inputs.property("projectDependencies", projectDependencies)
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
            }.map { (i, _) -> "${file.relativeTo(projectDir)}:${i + 1}" }
        }
        check(offenders.isEmpty()) { "android.*/androidx.activity outside Android source sets of :shared:ui: $offenders" }
        logger.lifecycle("checkUiBoundary: project deps ${projectDependencies.get()}, ${sources.files.size} non-Android sources clean")
    }
}
tasks.withType<KotlinCompilationTask<*>>().configureEach { dependsOn(checkUiBoundary) }
tasks.named("check") { dependsOn(checkUiBoundary) }
