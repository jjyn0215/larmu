// The new Android app (docs/native-migration-plan.md 2.1, ADR 0031, ADR 0034): a build of its own, independent of the
// repository's root build (no :shared, no KMP plugins, no enableAndroid flags). Run from the repository root with
// `android/gradlew -p android …` (this build's own wrapper: the root ./gradlew is the root build's Gradle 9.3.1, too old for
// AGP 9.5) or open android/ in Android Studio.
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "larmu-android"

include(":app")
include(":core:logic")
include(":core:data")
include(":core:alarm")
include(":core:designsystem")
include(":feature:today")
include(":feature:edit")
include(":feature:ringing")
include(":feature:readiness")
include(":feature:account")
