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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "DailyTool"
include(":app")
include(":ai_model_pack")
include(":image_model_pack")
include(":core:common")
include(":core:designsystem")
include(":core:storage")
include(":core:modeldelivery")
include(":engine:llm")
include(":engine:image")
include(":engine:document")
include(":domain:skills")
include(":feature:studio")
 