// The Apple build of Ebbflow's shared engine. It stands apart from the root build because Xcode 26 needs a
// newer Kotlin than Android and Hyle are on. The engine itself is read from ../../core-rhythm, never copied.
pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "ebbflow-ios-core"
