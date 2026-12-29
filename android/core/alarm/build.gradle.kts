// The alarm core (R2, ADR 0016, ADR 0034, ADR 0038): AlarmManager scheduling, receivers, the ringing foreground service and its
// notifications, the device-protected copy, boot and time-change recovery, WorkManager reconcile. The ringing screen is
// :feature:ringing (ADR 0038). The manifest components keep the old
// app's class names (app.larmu.engine.*, android/README.md) so reservations made before an update still reach them.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // The Direct Boot copy (ADR 0041) is kotlinx-serialization JSON, as :core:logic's protocol codec is.
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.larmu.core.alarm"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
    }
    defaultConfig { minSdk = libs.versions.android.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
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

/**
 * The bundled alarm sounds (docs/sound-plan.md 1.2·6): ui-contract/sound/manifest.json lists them; each is copied as
 * res/raw/<id> (its Ogg Vorbis copy, the WAV only when it has none) into a generated res directory, with the manifest as
 * res/raw/larmu_sounds (the ramps). ui-contract/sound is the only copy. Every listed sound must have its file.
 */
abstract class BundledSounds : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val from: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val raw = outputDir.get().dir("raw").asFile
        raw.deleteRecursively()
        raw.mkdirs()
        val manifest = from.get().file("manifest.json").asFile
        @Suppress("UNCHECKED_CAST")
        val sounds = (groovy.json.JsonSlurper().parse(manifest) as Map<String, Any?>)["sounds"] as List<Map<String, Any?>>
        check(sounds.isNotEmpty()) { "no sounds in $manifest" }
        sounds.forEach { sound ->
            val id = sound["id"] as String
            check(Regex("[a-z][a-z0-9_]*").matches(id)) { "$id is not a resource name" }
            val name = (sound["ogg"] ?: sound["file"]) as String
            val file = from.get().file(name).asFile
            check(file.isFile) { "$id: no $file" }
            file.copyTo(raw.resolve("$id.${file.extension}"))
        }
        manifest.copyTo(raw.resolve("larmu_sounds.json"))
    }
}

val bundledSounds = tasks.register<BundledSounds>("bundledSounds") {
    from.set(layout.settingsDirectory.dir("../ui-contract/sound"))
    outputDir.set(layout.buildDirectory.dir("generated/sounds/res"))
}

androidComponents {
    onVariants { variant -> variant.sources.res?.addGeneratedSourceDirectory(bundledSounds, BundledSounds::outputDir) }
}

dependencies {
    api(project(":core:data"))
    implementation(project(":core:logic"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // The periodic reconcile (PRD 6.3.6): a unique periodic work whose worker Hilt builds (androidx.hilt).
    api(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.room.runtime)
    testImplementation(libs.androidx.work.testing)
}
