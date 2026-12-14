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
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Voxentra"

include(":app")
include(":core:model")
include(":core:interaction")
include(":core:security")
include(":core:storage")
include(":core:ui")
include(":core:language")
include(":core:voice")
include(":feature:diagnostics")
include(":feature:assistant")
include(":feature:review")
include(":feature:settings")
include(":provider:mock")
include(":provider:mpesa")
