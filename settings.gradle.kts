pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "AuraHUD"
include(":app", ":core-contract", ":hud-renderer", ":hardware",
    ":feature-utility", ":feature-assistant", ":companion-transport", ":phone-companion")

include(":system-control", ":wireless-bridge")
