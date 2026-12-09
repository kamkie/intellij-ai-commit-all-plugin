import org.jetbrains.intellij.platform.gradle.extensions.intellijPlatform

// These libraries belong to the settings plugin and resolve before project dependencies.
buildscript {
    dependencies {
        constraints {
            add("classpath", "com.fasterxml.jackson:jackson-bom:${providers.gradleProperty("jackson2Version").get()}")
            add("classpath", "org.jsoup:jsoup:${providers.gradleProperty("jsoupVersion").get()}")
        }
    }
}

plugins {
    id("org.jetbrains.intellij.platform.settings") version "2.20.1"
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
        // Resolve Central artifacts from Google's mirror and give IDE installers their native repositories.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "GoogleMavenCentralMirror" }
        intellijPlatform {
            defaultRepositories()
        }
        mavenCentral()
    }
}

rootProject.name = "ai-commit-all"
