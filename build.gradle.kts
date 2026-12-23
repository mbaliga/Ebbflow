plugins {
    // Every plugin is declared once here, so they all share one classloader. The Kotlin Android plugin
    // must see AGP's classes when :app applies it; with AGP only in :app's own classloader it fails with
    // "Could not generate a decorated class for type KotlinAndroidTarget" (first CI build, 2026-12-21).
    // Resolving a plugin needs no Android SDK; only :app applies the Android ones, and :app is included
    // only when local.properties has sdk.dir.
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
