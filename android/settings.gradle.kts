pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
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

rootProject.name = "HatchZip"

include(":app")
include(":core:ui")
include(":core:data")
include(":core:filesystem")
include(":core:engine")
include(":feature:home")
include(":feature:browser")
include(":feature:archive")
include(":feature:tasks")
include(":feature:settings")
include(":feature:onboarding")
