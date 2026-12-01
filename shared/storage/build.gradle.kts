import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.sqldelight)
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
if (enableAndroid) apply(plugin = "com.android.kotlin.multiplatform.library")
kotlin {
    jvm() 
    if (enableAndroid) extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") { namespace = "app.larmu.storage"; compileSdk = 37; minSdk = 29 }
    if (providers.gradleProperty("enableIos").getOrElse("false").toBoolean()) { iosArm64(); iosSimulatorArm64() }
    jvmToolchain(17)
    sourceSets.commonMain.dependencies { api(project(":shared")); implementation(libs.sqldelight.runtime) }
    sourceSets.jvmTest.dependencies { implementation(kotlin("test")); implementation(libs.sqldelight.sqlite.driver) }
}
// Schema version = number of .sqm migrations + 1 (v1 = M0 reservation_ledger, v2 = M1 ledger, v3 = M2 engine, v4 = P8 drafts/grants/revocations,
// v5 = queued revokes read from the outbox only, server-confirmed device receiving/sharing, v6 = refused revocations release the session revoke,
// v7 = SOUND_ONLY ringing mode, v8 = DISMISSED_HERE marks, v9 = OPT_OUT outbox rows, v10 = the account session's device ID,
// v11 = the cursor's high-water mark, v12 = this device's binding revision, v13 = S1-d9 ringable bounds, v14 = the desktop's IN_PROCESS reservation).
sqldelight { databases { create("AlarmDatabase") { packageName.set("app.larmu.storage") } } }
