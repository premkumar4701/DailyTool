plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.premkumar4701.dailytool.core.modeldelivery"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 28
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Note: `:ai_model_pack` (`packName = "ai_models"`) is wired on `:app` via `assetPacks += listOf(":ai_model_pack")`
    // because AGP restricts `assetPacks` to application modules.
    api(libs.androidx.activity.compose)
    implementation(libs.play.asset.delivery)
    implementation(libs.play.asset.delivery.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.play.asset.delivery)
}
