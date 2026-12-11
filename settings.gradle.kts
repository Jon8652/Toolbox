pluginManagement {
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

rootProject.name = "Toolbox"
include(":app", ":core:processing", ":core:jobs", ":core:catalog", ":core:media")
include(":feature:pdf", ":feature:image", ":feature:text", ":feature:video", ":feature:convert")
include(":feature:audio", ":feature:files", ":feature:security", ":feature:devtools", ":feature:media")
