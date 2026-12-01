pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "larmu"
include(":shared", ":shared:conformance", ":shared:client", ":server")
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
val enableIos = providers.gradleProperty("enableIos").getOrElse("false").toBoolean()
// Desktop (M10) defaults to the Android flag, as in :shared:ui; -PenableAndroid=false -PenableDesktop=true builds it without the Android SDK.
val enableDesktop = providers.gradleProperty("enableDesktop").getOrElse(enableAndroid.toString()).toBoolean()
if (enableAndroid) include(":androidApp")
if (enableAndroid || enableIos || enableDesktop) include(":shared:storage")
if (enableAndroid || enableDesktop) include(":shared:ui", ":shared:engine", ":shared:appcore")
if (enableDesktop) include(":desktopApp")
