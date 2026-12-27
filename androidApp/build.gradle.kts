plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

val appVersion = (findProperty("appVersion") as String?)?.removePrefix("v")?.ifBlank { null } ?: "2.0.0-dev"

fun signingSetting(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: (findProperty(propName) as String?)?.takeIf { it.isNotBlank() }

val releaseKeystorePath = signingSetting("ANDROID_KEYSTORE_PATH", "androidKeystorePath")
val releaseKeystorePassword = signingSetting("ANDROID_KEYSTORE_PASSWORD", "androidKeystorePassword")
val releaseKeyAlias = signingSetting("ANDROID_KEY_ALIAS", "androidKeyAlias")
val releaseKeyPassword = signingSetting("ANDROID_KEY_PASSWORD", "androidKeyPassword")

android {
    namespace = "com.guitarcraft.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.guitarcraft.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 10
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseKeystoreFile = releaseKeystorePath?.let(::file)?.takeIf { it.isFile }
    if (releaseKeystoreFile != null &&
        releaseKeystorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null
    ) {
        signingConfigs {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.activity.compose)
    androidTestImplementation(project(":core"))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
