// Plugins resolved once for every module (versions in gradle/libs.versions.toml). kotlin.jvm also puts the Kotlin Gradle
// plugin of the catalog on the classpath, which AGP's built-in Kotlin then uses for the Android modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
}
