import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget

// Test-only conformance runner: judges shared/fixtures with the shared domain. Consumed only by test source
// sets (:shared commonTest, :server test); never by androidApp or the server runtime classpath.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
if (enableAndroid) apply(plugin = "com.android.kotlin.multiplatform.library")
kotlin {
    jvmToolchain(17)
    jvm()
    if (enableAndroid) extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") { namespace = "app.larmu.shared.conformance"; compileSdk = 37; minSdk = 29 }
    if (providers.gradleProperty("enableIos").getOrElse("false").toBoolean()) { iosArm64(); iosSimulatorArm64() }
    applyDefaultHierarchyTemplate()
    sourceSets.commonMain.dependencies { api(project(":shared")) }
}
