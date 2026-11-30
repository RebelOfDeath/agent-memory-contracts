import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    application
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":core"))
}

application {
    mainClass.set("formalcontracts.replication.MainKt")
}

// Run from the repository root so that the default output directory is ./out.
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
