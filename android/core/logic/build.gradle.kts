// Alarm logic in plain Kotlin/JVM (native-migration-plan 2.1, ADR 0034): times and occurrence plans, IDs, recovery, the member
// reducer and reconcile, revision/epoch, consent and reconsent, drafts and merge, sounds, sun times, the protocol codec. No
// Android SDK: a JVM module cannot compile against it. java.time is the clock (the device's tzdb on Android); the only library
// is kotlinx-serialization (the protocol codec).
//
// The shared/fixtures runner (R1, SPEC.md 7) is this module's test: FixtureConformanceTest reads the repository's
// shared/fixtures and this folder's fixture-manifest.json, both declared as test inputs.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

val fixturesDir: Directory = layout.settingsDirectory.dir("../shared/fixtures")

// The sun times' zone table (SPEC.md 6.2) at run time: shared/fixtures/data/zone-coordinates.json as a resource of this module,
// so the app and the runner read the same table.
val zoneTable = tasks.register<Sync>("zoneTable") {
    from(fixturesDir.file("data/zone-coordinates.json"))
    into(layout.buildDirectory.dir("generated/zoneTable/app/larmu/core/logic/sun"))
}
sourceSets.main {
    resources.srcDir(zoneTable.map { layout.buildDirectory.dir("generated/zoneTable") })
}

/** The fixtures and the manifest as inputs of the test (relative paths: the build cache key does not hold this checkout's). */
abstract class FixtureInputs : CommandLineArgumentProvider {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val fixtures: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val manifest: RegularFileProperty
    override fun asArguments() = listOf(
        "-Dlarmu.fixtures=${fixtures.get().asFile.absolutePath}",
        "-Dlarmu.fixtureManifest=${manifest.get().asFile.absolutePath}",
    )
}

tasks.test {
    jvmArgumentProviders += objects.newInstance<FixtureInputs>().apply {
        fixtures.set(fixturesDir)
        manifest.set(layout.projectDirectory.file("fixture-manifest.json"))
    }
    // The runner judges with the JVM's tzdb (SPEC.md 2.4); a device's is judged on the device (native-migration-plan 3.4-5).
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
