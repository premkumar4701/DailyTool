@file:Suppress("UnstableApiUsage")

import com.android.build.api.artifact.SingleArtifact
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "io.github.premkumar4701.dailytool"
    compileSdk {
        version = release(37)
    }

    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "io.github.premkumar4701.dailytool"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters.clear()
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release"
                )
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
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    androidResources {
        noCompress += listOf("gguf", "bin", "tflite")
    }
    assetPacks += listOf(":ai_model_pack")
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

androidComponents {
    onVariants { variant ->
        // Dynamic GGML backends (dlopen from nativeLibraryDir) are debug-only; release links statically
        // so .so files stay compressed inside the APK without double-storing on disk.
        variant.packaging.jniLibs.useLegacyPackaging.set(variant.buildType != "release")

        if (variant.buildType == "release") {
            val variantCap = variant.name.replaceFirstChar(Char::uppercase)
            val verifyAirGap = tasks.register<VerifyNoInternetPermissionTask>(
                "verify${variantCap}NoInternetPermission"
            ) {
                mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                reportFile.set(
                    layout.buildDirectory.file("reports/airgap/${variant.name}-manifest-check.txt")
                )
            }
            tasks.matching {
                it.name in setOf(
                    "package$variantCap",
                    "assemble$variantCap",
                    "package${variantCap}Bundle",
                    "bundle$variantCap",
                    "check"
                )
            }.configureEach {
                dependsOn(verifyAirGap)
            }
        }
    }
}

/**
 * Enforces NFR-01 Air-Gap Privacy by failing release builds if any dependency merges INTERNET.
 */
abstract class VerifyNoInternetPermissionTask : DefaultTask() {
    @get:InputFile
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val manifestFile = mergedManifest.get().asFile
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifestFile)

        val androidNs = "http://schemas.android.com/apk/res/android"
        val forbidden = listOf("uses-permission", "uses-permission-sdk-23").any { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).any { idx ->
                val el = nodes.item(idx) as? org.w3c.dom.Element ?: return@any false
                val name = el.getAttributeNS(androidNs, "name").ifBlank {
                    el.getAttribute("android:name")
                }
                name == "android.permission.INTERNET"
            }
        }

        if (forbidden) {
            throw GradleException(
                "NFR-01 Air-Gap violation: android.permission.INTERNET was found in merged release manifest: ${manifestFile.absolutePath}"
            )
        }

        val out = reportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText("PASS: android.permission.INTERNET absent from ${manifestFile.name}\n")
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.play.asset.delivery)
    implementation(libs.play.asset.delivery.ktx)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.requery.sqlite.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
