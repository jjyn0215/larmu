// Alarm logic in plain Kotlin/JVM (native-migration-plan 2.1, ADR 0034): occurrence plans, IDs, recovery, reconcile, reducers,
// consent and snooze gates, revision/epoch, the protocol codec, and the shared/fixtures runner (R1). No Android SDK: a JVM
// module cannot compile against it. R1 adds kotlinx-datetime and kotlinx-serialization, nothing else.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
}
