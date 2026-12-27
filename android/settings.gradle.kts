pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "PcPower"
include(":core")
// 안드로이드 SDK 없이 통신 부분만 검사할 때: gradle -PcoreOnly :core:test
if (!providers.gradleProperty("coreOnly").isPresent) include(":app")
