plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.premkumar4701.dailytool.engine.document"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:storage"))
    testImplementation(libs.junit)
}
