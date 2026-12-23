import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The engine of every Ebbflow app. The jvm target serves Android and Ubuntu Touch; the iPhone app builds
// commonMain and nativeMain itself (ios/). The Linux target keeps the shared code honest: it does not compile
// if something only Java has slips in, and its tests run the plain Kotlin twins of what Java brings along.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // Bytecode stays at 17 so :app (JVM 17) can consume it; any JDK 17+ can build it.
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    linuxX64()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.datetime)
        }
        // What any store has to do, in a folder of its own so the Android app can check Room against it too.
        commonTest { kotlin.srcDir("src/storeContract/kotlin"); dependencies { implementation(kotlin("test")) } }
        jvmTest.dependencies { implementation(libs.junit) }
    }
}

tasks.named<Test>("jvmTest") { useJUnit() }
tasks.register("test") { group = "verification"; description = "The engine's tests on Java."; dependsOn("jvmTest") }
