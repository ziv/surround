import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The command-line tool for the computer. It runs the same processing core as the app.
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

application {
    applicationName = "surround"
    mainClass = "com.zivperry.surround.cli.MainKt"
}

dependencies {
    implementation(project(":core"))
}
