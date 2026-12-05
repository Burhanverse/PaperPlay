plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    android {
        namespace = "io.max.paperplay.ui"
        compileSdk = 37
        minSdk = 26
        // Without this the KMP Android library does not package composeResources into the APK assets.
        androidResources.enable = true
        compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
    jvm {
        compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(libs.compose.material3)
            implementation(compose.components.resources)
            // @Preview for commonMain; Android Studio and IntelliJ render it for the Android and desktop targets.
            implementation(compose.components.uiToolingPreview)
            implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
            implementation(libs.backdrop)
            implementation(project(":core"))
            implementation(project(":player"))
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            // Camera picture and QR decoding, both Apache 2.0, no Google services needed.
            implementation("androidx.camera:camera-core:1.4.2")
            implementation("androidx.camera:camera-camera2:1.4.2")
            implementation("androidx.camera:camera-lifecycle:1.4.2")
            implementation("androidx.camera:camera-view:1.4.2")
            implementation("com.google.zxing:core:3.5.3")
            implementation(compose.uiTooling)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // The graphics engine of this machine, so tests can build shapes and paths.
        jvmMain.dependencies {
            implementation(project(":platformLinux"))
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
        }
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("stability_config.conf"))
}

compose.resources {
    publicResClass = false
    packageOfResClass = "io.max.paperplay.ui.res"
}
