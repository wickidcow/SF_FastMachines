import org.gradle.api.file.DuplicatesStrategy
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.10"
    id("com.gradleup.shadow") version "9.6.1"
    id("xyz.jpenilla.run-paper") version "3.0.2"
}

repositories {
    mavenLocal()
    mavenCentral()
    maven("https://central.sonatype.com/repository/maven-snapshots/")
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.norain.city/snapshots")
    maven("https://repo.alessiodp.com/releases/")
    maven("https://jitpack.io")
}

val slimefunVersion = providers.gradleProperty("slimefunVersion").orElse("DEV-SNAPSHOT")
val paperVersion = providers.gradleProperty("paperVersion").orElse("1.21.11-R0.1-SNAPSHOT")
val targetJvm = providers.gradleProperty("targetJvm").orElse("21").get().toInt()

dependencies {
    fun compileOnlyAndTestImpl(dependencyNotation: Any) {
        compileOnly(dependencyNotation)
        testImplementation(dependencyNotation)
    }

    compileOnly(kotlin("stdlib"))
    compileOnly(kotlin("reflect"))
    compileOnlyAndTestImpl("io.papermc.paper:paper-api:${paperVersion.get()}")
    compileOnlyAndTestImpl("com.github.slimefun:Slimefun:${slimefunVersion.get()}")
    compileOnly("net.guizhanss:SlimefunTranslation:e6da231617") { isTransitive = false }
    compileOnly("com.github.schntgaispock:SlimeHUD:1.3.0") { isTransitive = false }
    compileOnly("com.github.SlimefunGuguProject:InfinityExpansion:bebf0bd0f9") { isTransitive = false }
    compileOnly("com.github.VoperAD:SlimeFrame:8af2379a01") { isTransitive = false }
    compileOnly("net.guizhanss:InfinityExpansion2:8d3e6c40f6") { isTransitive = false }
    implementation("org.bstats:bstats-bukkit:3.1.0")
    implementation("net.guizhanss:guizhanlib-all:2.5.0")
    implementation("net.guizhanss:guizhanlib-kt-all:0.2.0")

    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

group = "net.guizhanss"
version = providers.gradleProperty("projectVersion").orElse("1.0.11").get()
description = "FastMachines maintained for Slimefun Legacy on Minecraft 1.21.11 through 26.3"

val mainPackage = "net.guizhanss.fastmachines"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
    sourceCompatibility = JavaVersion.toVersion(targetJvm)
    targetCompatibility = JavaVersion.toVersion(targetJvm)
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(targetJvm)
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        javaParameters = true
        jvmTarget = JvmTarget.fromTarget(targetJvm.toString())
    }
}

// Never emit a second, thin plugin JAR. The distributable plugin must always be the
// shaded JAR below so GuizhanLib cannot leak as an external runtime class dependency.
tasks.named("jar") {
    enabled = false
}

tasks.shadowJar {
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    fun doRelocate(from: String, to: String? = null) {
        val last = to ?: from.split(".").last()
        relocate(from, "$mainPackage.libs.$last")
    }

    doRelocate("net.byteflux.libby")
    doRelocate("net.guizhanss.guizhanlib")
    doRelocate("org.bstats")
    doRelocate("io.papermc.lib", "paperlib")
    archiveClassifier = ""
    archiveFileName.set("SF_FastMachines${project.version}.jar")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.runServer {
    downloadPlugins {
        url("https://builds.guizhanss.com/api/download/SlimefunGuguProject/Slimefun4/master/latest")
        url("https://blob.build/dl/SlimeHUD/Dev/latest")
    }
    jvmArgs("-Dcom.mojang.eula.agree=true")
    minecraftVersion("26.2")
}

tasks.test {
    useJUnitPlatform()
}
