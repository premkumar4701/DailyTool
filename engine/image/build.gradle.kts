plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.premkumar4701.dailytool.engine.image"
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
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.litert)
    implementation(libs.play.asset.delivery)
    testImplementation(libs.junit)
    testImplementation(libs.play.asset.delivery)
}
