// Ebbflow's core for Ubuntu Touch: the shared engine as it is, and what this phone needs around it.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
    // The same versions as Android, read from the same file.
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}
rootProject.name = "ebbflow-touch-core"
include(":core-rhythm")
project(":core-rhythm").projectDir = file("../../core-rhythm")
