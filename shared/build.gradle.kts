import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget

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
    if (enableAndroid) extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") {
        namespace = "app.larmu.shared"; compileSdk = 37; minSdk = 29
        // commonTest runs on the host JVM against the Android variant (:shared:testAndroidHostTest)...
        withHostTest {}
        // ...and, M2, as an instrumented test on a device/emulator, so the shared domain (conformance fixtures included)
        // is checked on ART with the device tzdb, not only on the host JVM (NFR-012). The test APK would otherwise
        // target minSdk 29, which Play Protect on API35 images blocks at install.
        withDeviceTestBuilder { sourceSetTreeName = "test" }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            targetSdk { version = release(37) }
        }
    }
    if (providers.gradleProperty("enableIos").getOrElse("false").toBoolean()) {
        iosArm64()
        iosSimulatorArm64()
    }
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies { api(libs.datetime); api(libs.serialization) }
        commonTest.dependencies { implementation(kotlin("test")); implementation(libs.serialization); implementation(project(":shared:conformance")) }
        if (enableAndroid) getByName("androidDeviceTest").dependencies { implementation(libs.androidx.test.runner); implementation(kotlin("test-junit")) }
    }
}
// PolicyVersionsTest reads the published policies' dates and the web's policy versions: a change to either file must run it
// again, not come back as a cached pass.
tasks.matching { it.name == "jvmTest" }.configureEach {
    inputs.file(rootProject.file("web/src/session/policy.ts")).withPropertyName("webPolicyVersions").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.file("docs/legal/effective.json")).withPropertyName("policyEffectiveDates").withPathSensitivity(PathSensitivity.RELATIVE)
}
// Generate the exact same JSON source for every commonTest target, including Native.
val generateFixtures by tasks.registering {
    inputs.dir("fixtures")
    // The Kotlin runner's manifest (shared/fixtures/SPEC.md 7): which suites it applies.
    inputs.file("conformance/fixture-manifest.json")
    val target = layout.buildDirectory.dir("generated/fixtures")
    outputs.dir(target)
    doLast {
        // Embed UTF-8 bytes as hex chunks, never interpolate fixture text into Kotlin source: this preserves
        // dollar signs, triple quotes and escaped JSON exactly. Chunks stay under the JVM constant/method limits.
        // Suites are the top-level *.json; data/*.json are tables a suite names (SPEC.md 1), keyed by their relative path.
        val fixtures = file("fixtures").listFiles()!!.filter { it.extension == "json" }.sortedBy { it.name }
        val data = file("fixtures/data").listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.name }
        fun text(file: File) = "fixtureText(\n    " + file.readBytes().joinToString("") { "%02x".format(it) }
            .chunked(16_000).joinToString(",\n    ") { "\"$it\"" } + ")"
        fun property(name: String) = "fixture" + name.replaceFirstChar { it.uppercase() }
        val declarations = fixtures.joinToString("\n") { fixture ->
            "internal val ${property(fixture.nameWithoutExtension)}: String by lazy { ${text(fixture)} }"
        }
        val index = fixtures.joinToString(", ") { "\"${it.nameWithoutExtension}\" to ${property(it.nameWithoutExtension)}" }
        val dataIndex = data.joinToString(",\n    ") { "\"data/${it.name}\" to ${text(it)}" }
        val output = target.get().file("app/larmu/shared/Fixture.kt").asFile
        output.parentFile.mkdirs()
        output.writeText(
            "package app.larmu.shared\n" +
                "private fun fixtureText(vararg hex: String): String {\n" +
                "    val all = hex.joinToString(\"\")\n" +
                "    return ByteArray(all.length / 2) { i -> all.substring(2 * i, 2 * i + 2).toInt(16).toByte() }.decodeToString()\n" +
                "}\n$declarations\ninternal val allFixtures: Map<String, String> by lazy { mapOf($index) }\n" +
                "internal val allFixtureData: Map<String, String> by lazy { mapOf(\n    $dataIndex) }\n" +
                "internal val conformanceManifest: String by lazy { ${text(file("conformance/fixture-manifest.json"))} }\n"
        )
    }
}
// Registering the task provider wires the dependency for every target's test compilation.
kotlin.sourceSets.commonTest { kotlin.srcDir(generateFixtures) }
