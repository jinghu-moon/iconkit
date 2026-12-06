pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    url = uri(providers.gradleProperty("iconkitRepository").get())
                }
            }
            filter {
                includeGroup("io.github.jinghu-moon")
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "iconkit-external-consumer"
