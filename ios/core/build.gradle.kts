import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    kotlin("multiplatform") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
}

val engine = file("../../core-rhythm/src")

kotlin {
    jvm() // only to run the tests on any machine
    val xcf = XCFramework("EbbflowCore")
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.compilations.getByName("main").cinterops.create("sqlite3")
        it.binaries.framework {
            baseName = "EbbflowCore"
            isStatic = true
            xcf.add(this)
        }
    }
    sourceSets {
        commonMain {
            kotlin.srcDir(engine.resolve("commonMain/kotlin"))
            dependencies {
                api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
                api("org.jetbrains.kotlinx:kotlinx-datetime:0.6.2")
            }
        }
        jvmMain {
            kotlin.srcDir(engine.resolve("jvmMain/kotlin"))
            dependencies { implementation("org.xerial:sqlite-jdbc:3.47.1.0") }
        }
        nativeMain { kotlin.srcDir(engine.resolve("nativeMain/kotlin")) }
        commonTest {
            // The engine's own check of what a store must do.
            kotlin.srcDir(engine.resolve("commonTest/kotlin")).include("**/StoreContract.kt", "ai/ebbflow/ios/**")
            dependencies { implementation(kotlin("test")) }
        }
    }
}
