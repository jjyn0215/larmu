import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget

// M10 L1 (docs/m10-linux-plan.md §1): the ringing engine and its server contract, shared by Android and the desktop app so
// the planning, reducer and remote-effect code is never copied. Plain Kotlin over :shared, the local ledger and the API
// client; each app implements the OS ports (OsAlarmPort, RingingPort, EngineEnv, DirectBootStore). No UI, no server, no
// Android SDK (checkEngineBoundary).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
if (enableAndroid) apply(plugin = "com.android.kotlin.multiplatform.library")
kotlin {
    jvmToolchain(17)
    jvm()
    if (enableAndroid) extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") { namespace = "app.larmu.engine.shared"; compileSdk = 37; minSdk = 29 }
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies { api(project(":shared")); api(project(":shared:storage")); api(project(":shared:client")); api(libs.coroutines) }
        jvmTest.dependencies {
            implementation(kotlin("test")); implementation(libs.sqldelight.sqlite.driver); implementation(libs.ktor.client.mock)
            implementation(libs.coroutines); implementation(libs.coroutines.test) // RingReporterTest: its 20 s beat on virtual time
        }
    }
}
tasks.matching { it.name == "jvmTest" }.configureEach { (this as Test).maxHeapSize = "1g" }

// AGENTS.md boundary for shared/engine: project dependencies only :shared, :shared:storage, :shared:client; no android.*,
// androidx.*, Compose, shared UI or server code in any source set — the engine uses no Android SDK at all (its Android side is
// androidApp's adapters behind the engine ports; M10 review 1). Runs before every compilation and with check.
val checkEngineBoundary by tasks.registering {
    val sources = fileTree("src") { include("**/*.kt") }
    inputs.files(sources).withPropertyName("sources")
    val projectDependencies = provider { configurations.flatMap { c -> c.dependencies.withType<ProjectDependency>().map { it.path } }.toSortedSet().toList() }
    inputs.property("projectDependencies", projectDependencies)
    val moduleDir = projectDir
    doLast {
        val allowed = setOf(":shared", ":shared:storage", ":shared:client")
        val extra = projectDependencies.get().filter { it !in allowed }
        check(extra.isEmpty()) { ":shared:engine may depend only on $allowed, found $extra" }
        val forbidden = Regex("""^\s*import\s+(android\.|androidx\.|org\.jetbrains\.compose\.|app\.larmu\.ui\.|app\.larmu\.server\.)""")
        val qualified = Regex("""(?<![\w.])(android\.[a-z]+\.[A-Z]|androidx\.[a-z])""")
        val offenders = sources.files.sorted().flatMap { file ->
            file.readLines().withIndex().filter { (_, line) ->
                val code = line.trimStart()
                forbidden.containsMatchIn(line) || (!code.startsWith("//") && !code.startsWith("*") && qualified.containsMatchIn(line))
            }.map { (i, _) -> "${file.relativeTo(moduleDir)}:${i + 1}" }
        }
        check(offenders.isEmpty()) { "Android, UI or server code in :shared:engine: $offenders" }
        logger.lifecycle("checkEngineBoundary: project deps ${projectDependencies.get()}, ${sources.files.size} sources clean")
    }
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach { dependsOn(checkEngineBoundary) }
tasks.named("check") { dependsOn(checkEngineBoundary) }
