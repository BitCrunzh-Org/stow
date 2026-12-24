plugins {
    id("stow.kotlin-jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    application
}

version = "0.1.0"

application {
    mainClass.set("app.stow.server.MainKt")
}

// Generates `ServerVersion` from the Gradle project version, so `/health` (AC-4)
// reports the version that was built.
val generateServerVersion =
    tasks.register("generateServerVersion") {
        val serverVersion = project.version.toString()
        val outputDir = layout.buildDirectory.dir("generated/serverVersion/kotlin")
        inputs.property("version", serverVersion)
        outputs.dir(outputDir)
        doLast {
            val file = outputDir.get().file("app/stow/server/ServerVersion.kt").asFile
            file.parentFile.mkdirs()
            file.writeText(
                """
            |package app.stow.server
            |
            |/** The server version, generated from the Gradle project version. */
            |object ServerVersion {
            |    const val value: String = "$serverVersion"
            |}
            |
                """.trimMargin(),
            )
        }
    }

kotlin.sourceSets.main {
    kotlin.srcDir(generateServerVersion)
}

dependencies {
    implementation(project(":shared:domain"))
    implementation(project(":shared:planner"))
    implementation(project(":shared:api"))

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.hikaricp)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.exposed.kotlin.datetime)
    implementation(libs.kotlinx.datetime)
    implementation(libs.flyway.core)
    runtimeOnly(libs.flyway.mysql)
    implementation(libs.db.scheduler)
    implementation(libs.angus.mail)
    implementation(libs.kotlinx.html)
    implementation(libs.slf4j.api)
    runtimeOnly(libs.mariadb.client)
    runtimeOnly(libs.logback.classic)

    testImplementation(kotlin("test-junit5"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.mariadb.client)
    testImplementation(libs.testcontainers.mariadb)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Test runs write their log files under build/, not into the source tree (AC-23).
tasks.withType<Test>().configureEach {
    systemProperty(
        "STOW_LOG_DIR",
        layout.buildDirectory
            .dir("test-logs")
            .get()
            .asFile.absolutePath,
    )
}

// HelperTextSourceTest (slice 005 T-26) and the tests of infra/ read these by path.
tasks.named<Test>("test") {
    inputs
        .files(
            rootProject.fileTree("shared/api/src/commonMain/kotlin/app/stow/api/helper"),
            rootProject.fileTree("infra"),
            rootProject.file(".gitignore"),
            fileTree("src/main"),
            file("build.gradle.kts"),
        ).withPropertyName("scannedFiles")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
