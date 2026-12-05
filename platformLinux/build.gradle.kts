plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvm()
    jvmToolchain(17)
    sourceSets {
        jvmMain.dependencies {
            implementation(libs.jna)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
