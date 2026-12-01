import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget

// M10 L5: the app layer both apps share between the engine (:shared:engine) and the shared screens (:shared:ui) — what turns
// the engine's state into the screens' models. :shared:ui may not see the engine and the engine may not see the UI, so this
// sits above both (docs/m10-linux-plan.md §1, a module the plan did not have: README M10). No Android SDK outside androidMain,
// no server (checkAppcoreBoundary).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
val enableDesktop = providers.gradleProperty("enableDesktop").getOrElse(enableAndroid.toString()).toBoolean()
if (enableAndroid) apply(plugin = "com.android.kotlin.multiplatform.library")
kotlin {
    jvmToolchain(17)
    if (enableDesktop) jvm()
    if (enableAndroid) extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") { namespace = "app.larmu.appcore"; compileSdk = 37; minSdk = 29 }
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies { api(project(":shared:engine")); api(project(":shared:ui")) }
    }
}

val checkAppcoreBoundary by tasks.registering {
    val sources = fileTree("src") { include("**/*.kt"); exclude("android*/**") }
    inputs.files(sources).withPropertyName("nonAndroidSources")
    val projectDependencies = provider { configurations.flatMap { c -> c.dependencies.withType<ProjectDependency>().map { it.path } }.toSortedSet().toList() }
    inputs.property("projectDependencies", projectDependencies)
    val moduleDir = projectDir
    doLast {
        val allowed = setOf(":shared:engine", ":shared:ui")
        val extra = projectDependencies.get().filter { it !in allowed }
        check(extra.isEmpty()) { ":shared:appcore may depend only on $allowed, found $extra" }
        val forbidden = Regex("""^\s*import\s+(android\.|androidx\.activity\.|app\.larmu\.server\.)""")
        val offenders = sources.files.sorted().flatMap { file ->
            file.readLines().withIndex().filter { (_, line) -> forbidden.containsMatchIn(line) }.map { (i, _) -> "${file.relativeTo(moduleDir)}:${i + 1}" }
        }
        check(offenders.isEmpty()) { "Android or server code outside androidMain of :shared:appcore: $offenders" }
        logger.lifecycle("checkAppcoreBoundary: project deps ${projectDependencies.get()}, ${sources.files.size} non-Android sources clean")
    }
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach { dependsOn(checkAppcoreBoundary) }
tasks.named("check") { dependsOn(checkAppcoreBoundary) }
