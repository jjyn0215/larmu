pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "larmu"
include(":shared", ":shared:conformance", ":shared:client", ":server")
if (providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()) include(":androidApp")
if (providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean() || providers.gradleProperty("enableIos").getOrElse("false").toBoolean()) include(":shared:storage")
if (providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean() || providers.gradleProperty("enableDesktop").getOrElse("false").toBoolean()) include(":shared:ui")
