pluginManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral() }
}
rootProject.name = "UltimatePhoneControl"
include(":app", ":core", ":design")
listOf("dashboard", "optimizer", "cleaner", "performance", "gaming", "battery", "apps", "settings", "automation", "diagnostics", "backup", "themes", "tools").forEach { include(":feature:$it") }
