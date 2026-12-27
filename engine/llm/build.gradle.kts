plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.premkumar4701.dailytool.engine.llm"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")

        externalNativeBuild {
            cmake {
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }

    buildTypes {
        debug {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DDAILYTOOL_DYNAMIC_BACKENDS=ON")
                }
            }
        }
        release {
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DDAILYTOOL_DYNAMIC_BACKENDS=OFF")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}
