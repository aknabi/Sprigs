pluginManagement { repositories { gradlePluginPortal(); google(); mavenCentral() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "Messenger"
include(":shared")
if (providers.gradleProperty("android").isPresent) include(":androidApp")
