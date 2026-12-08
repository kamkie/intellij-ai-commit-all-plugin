import org.jetbrains.intellij.platform.gradle.extensions.intellijPlatform

plugins {
    id("org.jetbrains.intellij.platform.settings") version "2.20.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // JetBrains publishes the verifier here; CI can resolve it even when Maven Central rate-limits its metadata.
        exclusiveContent {
            forRepository {
                maven("https://packages.jetbrains.team/maven/p/intellij-plugin-verifier/intellij-plugin-verifier")
            }
            filter {
                includeModule("org.jetbrains.intellij.plugins", "verifier-cli")
            }
        }
        mavenCentral()

        intellijPlatform {
            defaultRepositories()
        }
    }
}

rootProject.name = "ai-commit-all"
