import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The processing core: pure Kotlin, no Android classes, so the same code runs in the app
// and in the command-line tool.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        // Only APIs that exist in Java 11, so nothing here is missing on Android.
        freeCompilerArgs.add("-Xjdk-release=11")
    }
}

dependencies {
    testImplementation(libs.junit)
}
