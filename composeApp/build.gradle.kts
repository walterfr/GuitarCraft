import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

val appVersion = (findProperty("appVersion") as String?)?.removePrefix("v")?.ifBlank { null } ?: "1.0.0"

kotlin {
    jvm("desktop")
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val desktopMain by getting

        commonMain.dependencies {
            implementation(project(":core"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
        }

        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
        }
    }
}

android {
    namespace = "com.guitarcraft.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.guitarcraft.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = appVersion
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

compose.desktop {
    application {
        mainClass = "com.guitarcraft.app.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "GuitarCRAFT"
            packageVersion = appVersion.substringBefore('-')
            vendor = "GuitarCRAFT"
            description = "Guitar Tablature and Score Editor"

            val windowsIcon = project.file("src/desktopMain/resources/icons/GuitarCRAFT.ico")
            windows {
                menu = true
                shortcut = true
                menuGroup = "GuitarCRAFT"
                perUserInstall = true
                upgradeUuid = "9B7E4B2D-6C4A-4C93-9E14-7A2F5C8E31D0"
                iconFile.set(windowsIcon)
                fileAssociation(
                    mimeType = "application/x-guitar-pro-gp3",
                    extension = "gp3",
                    description = "Guitar Pro 3 Tablature",
                    iconFile = windowsIcon,
                )
                fileAssociation(
                    mimeType = "application/x-guitar-pro-gp4",
                    extension = "gp4",
                    description = "Guitar Pro 4 Tablature",
                    iconFile = windowsIcon,
                )
                fileAssociation(
                    mimeType = "application/x-guitar-pro-gp5",
                    extension = "gp5",
                    description = "Guitar Pro 5 Tablature",
                    iconFile = windowsIcon,
                )
                fileAssociation(
                    mimeType = "application/x-guitar-pro-gpx",
                    extension = "gpx",
                    description = "Guitar Pro 6 Tablature",
                    iconFile = windowsIcon,
                )
                fileAssociation(
                    mimeType = "application/x-guitar-pro-gp",
                    extension = "gp",
                    description = "Guitar Pro Tablature",
                    iconFile = windowsIcon,
                )
            }
        }
    }
}
