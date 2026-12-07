plugins {
    alias(libs.plugins.kotlinJvm)
    application
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    testImplementation(libs.kotlin.test)
}

application {
    mainClass.set("com.guitarcraft.cli.MainKt")
    applicationName = "guitarcraft-cli"
}
