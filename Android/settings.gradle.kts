pluginManagement {
    repositories {
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("androidx.*"); includeGroup("com.google.testing.platform"); includeGroupByRegex("com\\.google\\.android.*") } }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("androidx.*"); includeGroup("com.google.testing.platform"); includeGroupByRegex("com\\.google\\.android.*") } }
        mavenCentral()
    }
}
rootProject.name = "gdmuAYN"
include(":app", ":shared")
project(":shared").projectDir = file("../shared")
