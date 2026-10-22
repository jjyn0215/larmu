plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.library) apply false
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
if (enableAndroid) apply(plugin = "com.android.library")
kotlin {
    jvmToolchain(17)
    jvm()
    if (enableAndroid) androidTarget {
        // M2: the same commonTest (conformance fixtures included) also runs as an instrumented test on a device/emulator,
        // so the shared domain is checked on ART with the device tzdb, not only on the host JVM (NFR-012).
        @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
        instrumentedTestVariant.sourceSetTree.set(org.jetbrains.kotlin.gradle.plugin.KotlinSourceSetTree.test)
    }
    if (providers.gradleProperty("enableIos").getOrElse("false").toBoolean()) {
        iosArm64()
        iosSimulatorArm64()
    }
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies { api(libs.datetime); api(libs.serialization) }
        commonTest.dependencies { implementation(kotlin("test")); implementation(libs.serialization); implementation(project(":shared:conformance")) }
        if (enableAndroid) getByName("androidInstrumentedTest").dependencies { implementation(libs.androidx.test.runner); implementation(kotlin("test-junit")) }
    }
}
if (enableAndroid) extensions.configure<com.android.build.gradle.LibraryExtension> {
    namespace = "app.larmu.shared"; compileSdk = 35
    defaultConfig { minSdk = 29; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    // The instrumented test APK would otherwise target minSdk 29, which Play Protect on API35 images blocks at install.
    testOptions { targetSdk = 35 }
}
// Generate the exact same JSON source for every commonTest target, including Native.
val generateFixtures by tasks.registering {
    inputs.dir("fixtures")
    val target = layout.buildDirectory.dir("generated/fixtures")
    outputs.dir(target)
    doLast {
        // Embed UTF-8 bytes as hex chunks, never interpolate fixture text into Kotlin source: this preserves
        // dollar signs, triple quotes and escaped JSON exactly. Chunks stay under the JVM constant/method limits.
        val fixtures = file("fixtures").listFiles()!!.filter { it.extension == "json" }.sortedBy { it.name }
        fun property(name: String) = "fixture" + name.replaceFirstChar { it.uppercase() }
        val declarations = fixtures.joinToString("\n") { fixture ->
            val hex = fixture.readBytes().joinToString("") { "%02x".format(it) }
            val chunks = hex.chunked(16_000).joinToString(",\n    ") { "\"$it\"" }
            "internal val ${property(fixture.nameWithoutExtension)}: String by lazy { fixtureText(\n    $chunks) }"
        }
        val index = fixtures.joinToString(", ") { "\"${it.nameWithoutExtension}\" to ${property(it.nameWithoutExtension)}" }
        val output = target.get().file("app/larmu/shared/Fixture.kt").asFile
        output.parentFile.mkdirs()
        output.writeText(
            "package app.larmu.shared\n" +
                "private fun fixtureText(vararg hex: String): String {\n" +
                "    val all = hex.joinToString(\"\")\n" +
                "    return ByteArray(all.length / 2) { i -> all.substring(2 * i, 2 * i + 2).toInt(16).toByte() }.decodeToString()\n" +
                "}\n$declarations\ninternal val allFixtures: Map<String, String> by lazy { mapOf($index) }\n"
        )
    }
}
// Registering the task provider wires the dependency for every target's test compilation.
kotlin.sourceSets.commonTest { kotlin.srcDir(generateFixtures) }
