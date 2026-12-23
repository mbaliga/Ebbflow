plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core-rhythm"))
    implementation(libs.kotlinx.serialization.json)
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")
    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
}

// The engine's own list of what a store must do.
val contract by tasks.registering(Sync::class) {
    from("../../core-rhythm/src/storeContract/kotlin/ai/ebbflow/rhythm/StoreContract.kt")
    into(layout.buildDirectory.dir("contract"))
}
kotlin.sourceSets.test { kotlin.srcDir(contract) }

val number = file("../VERSION").readText().trim()
val stamp by tasks.registering {
    val out = layout.buildDirectory.dir("stamp"); val n = number
    outputs.dir(out); inputs.property("number", n)
    doLast { out.get().file("ebbflow.version").asFile.writeText(n) }
}
sourceSets.main { resources.srcDir(stamp) }

tasks.jar {
    archiveFileName = "ebbflow-touch.jar"
    // By name and in one order, so that Java's archive of loaded classes fits (package/parts.sh).
    val libraries = configurations.runtimeClasspath.map { c -> c.filter { it.isFile }.map { it.name }.sorted().joinToString(" ") }
    manifest { attributes("Main-Class" to "ai.ebbflow.touch.MainKt", "Class-Path" to libraries) }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

/** What goes into the package beside the Java runtime. */
val jars by tasks.registering(Sync::class) {
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("jars"))
}

tasks.test {
    useJUnit()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
