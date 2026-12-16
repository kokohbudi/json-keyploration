import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

group = "dev.jsonkeys"
version = "0.1.2"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        // -PideaPath=/path/to/IntelliJ IDEA.app; falls back to downloading 2026.2 when the path is absent
        val idePath = providers.gradleProperty("ideaPath").getOrElse("/Applications/IntelliJ IDEA.app")
        if (file(idePath).exists()) local(idePath) else intellijIdea("2026.2")
        bundledPlugin("com.intellij.modules.json")
        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_21) } }
// the IntelliJ Platform plugin raises the task's target to the running JDK, so set it on the tasks too
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { compilerOptions.jvmTarget.set(JvmTarget.JVM_21) }

intellijPlatform {
    pluginConfiguration { ideaVersion { sinceBuild = "262" } }
}
