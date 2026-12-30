@file:Suppress("UnstableApiUsage")

import com.android.build.api.artifact.SingleArtifact
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.premkumar4701.dailytool"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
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
    }

    buildTypes {
        debug {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        release {
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("staging") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    sourceSets {
        getByName("staging") {
            kotlin.directories.add("src/debug/java")
            java.directories.add("src/debug/java")
            assets.directories.add("src/debug/assets")
            res.directories.add("src/debug/res")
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
    assetPacks += listOf(":ai_model_pack", ":image_model_pack")
    val isDebugBundleBuild = gradle.startParameter.taskNames.any {
        val name = it.substringAfterLast(':')
        name.equals("bundle", ignoreCase = true) || name.startsWith("bundleDebug", ignoreCase = true)
    }
    if (isDebugBundleBuild) {
        sourceSets.getByName("debug").assets.directories.clear()
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

androidComponents {
    onVariants { variant ->
        // Dynamic GGML backends (dlopen from nativeLibraryDir) are debug-only; release and staging
        // link statically so .so files stay compressed inside the APK without double-storing on disk.
        variant.packaging.jniLibs.useLegacyPackaging.set(variant.buildType == "debug")

        val bt = variant.buildType
        if (bt == "release" || bt == "staging") {
            val variantCap = variant.name.replaceFirstChar(Char::uppercase)
            val verifyAirGap = tasks.register<VerifyNoInternetPermissionTask>(
                "verify${variantCap}NoInternetPermission"
            ) {
                mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                reportFile.set(
                    layout.buildDirectory.file("reports/airgap/${variant.name}-manifest-check.txt")
                )
            }
            val verifyNoAllowBackup = tasks.register<VerifyNoAllowBackupTask>(
                "verify${variantCap}NoAllowBackup"
            ) {
                mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                reportFile.set(
                    layout.buildDirectory.file("reports/airgap/${variant.name}-allowbackup-check.txt")
                )
            }
            val verify16Kb = tasks.register<Verify16KbAlignmentTask>(
                "verify${variantCap}16KbAlignment"
            ) {
                nativeLibsDir.set(
                    layout.buildDirectory.dir(
                        "intermediates/merged_native_libs/${variant.name}/merge${variantCap}NativeLibs/out/lib"
                    )
                )
                allowedAbis.set(
                    android.buildTypes.getByName(bt).ndk.abiFilters.toSet()
                )
                dependsOn("merge${variantCap}NativeLibs")
                reportFile.set(
                    layout.buildDirectory.file("reports/alignment/${variant.name}-16kb-check.txt")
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
                dependsOn(verifyAirGap, verifyNoAllowBackup, verify16Kb)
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

/**
 * Enforces NFR-01 Privacy by failing release/staging builds if android:allowBackup is not
 * explicitly set to false in the merged manifest.
 */
abstract class VerifyNoAllowBackupTask : DefaultTask() {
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
        val appNodes = doc.getElementsByTagName("application")
        if (appNodes.length == 0) {
            throw GradleException(
                "NFR-01 Privacy check failed: <application> element missing from ${manifestFile.absolutePath}"
            )
        }
        val appEl = appNodes.item(0) as org.w3c.dom.Element
        val allowBackup = appEl.getAttributeNS(androidNs, "allowBackup").ifBlank {
            appEl.getAttribute("android:allowBackup")
        }

        if (!allowBackup.equals("false", ignoreCase = true)) {
            throw GradleException(
                "NFR-01 Privacy violation: android:allowBackup must be explicitly \"false\" in merged manifest " +
                    "(found \"${allowBackup.ifBlank { "<unset, defaults to true>" }}\"): ${manifestFile.absolutePath}"
            )
        }

        val out = reportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText("PASS: android:allowBackup=false in ${manifestFile.name}\n")
    }
}

/**
 * Enforces NFR-05 16 KB ELF page-size alignment by parsing ELF program headers directly
 * in Kotlin (no external readelf dependency) and failing if any PT_LOAD p_align < 0x4000.
 */
abstract class Verify16KbAlignmentTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeLibsDir: DirectoryProperty

    @get:Input
    abstract val allowedAbis: SetProperty<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val root = nativeLibsDir.get().asFile
        val abis = allowedAbis.get()
        val soFiles = root.walkTopDown()
            .filter { file ->
                if (!file.isFile || file.extension != "so") return@filter false
                val abi = file.relativeTo(root).path.substringBefore(File.separatorChar)
                abis.isEmpty() || abi in abis
            }
            .sortedBy { it.relativeTo(root).path }
            .toList()

        if (soFiles.isEmpty()) {
            throw GradleException(
                "16 KB alignment check found no .so files for ABIs=$abis under ${root.absolutePath}"
            )
        }

        val minAlign = 0x4000UL
        val failures = mutableListOf<String>()
        val reportLines = mutableListOf<String>()

        for (so in soFiles) {
            val relPath = so.relativeTo(root).path
            val ptLoadAligns = readPtLoadAlignments(so)
            if (ptLoadAligns.isEmpty()) {
                failures += "$relPath: no PT_LOAD segments found"
                reportLines += "FAIL: $relPath (no PT_LOAD segments)"
                continue
            }
            val bad = ptLoadAligns.withIndex().filter { (_, align) -> align.toULong() < minAlign }
            if (bad.isNotEmpty()) {
                val detail = bad.joinToString(", ") { (idx, align) ->
                    "PT_LOAD[$idx] p_align=0x${align.toULong().toString(16)}"
                }
                failures += "$relPath: $detail (< 0x4000)"
                reportLines += "FAIL: $relPath ($detail)"
            } else {
                val summary = ptLoadAligns.joinToString(", ") {
                    "0x${it.toULong().toString(16)}"
                }
                reportLines += "PASS: $relPath ($summary)"
            }
        }

        val out = reportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(reportLines.joinToString("\n") + "\n")

        if (failures.isNotEmpty()) {
            throw GradleException(
                "NFR-05 16 KB ELF alignment violation (< 0x4000):\n" +
                    failures.joinToString("\n") { "  - $it" }
            )
        }
    }

    private fun readPtLoadAlignments(file: File): List<Long> {
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 52) {
                throw GradleException("Invalid ELF file (too small): ${file.name} ($fileLen bytes)")
            }
            val eIdent = ByteArray(16)
            raf.readFully(eIdent)
            if (eIdent[0] != 0x7f.toByte() ||
                eIdent[1] != 'E'.code.toByte() ||
                eIdent[2] != 'L'.code.toByte() ||
                eIdent[3] != 'F'.code.toByte()
            ) {
                throw GradleException("Invalid ELF magic in ${file.absolutePath}")
            }

            val eiClass = eIdent[4].toInt() and 0xFF // 1 = ELF32, 2 = ELF64
            val eiData = eIdent[5].toInt() and 0xFF  // 1 = LE, 2 = BE
            val byteOrder = when (eiData) {
                1 -> ByteOrder.LITTLE_ENDIAN
                2 -> ByteOrder.BIG_ENDIAN
                else -> throw GradleException("Unsupported ELF endianness ($eiData) in ${file.name}")
            }

            val headerSize = when (eiClass) {
                1 -> 52
                2 -> 64
                else -> throw GradleException("Unsupported ELF class ($eiClass) in ${file.name}")
            }
            if (fileLen < headerSize) {
                throw GradleException("Truncated ELF header in ${file.name}")
            }

            val headerBytes = ByteArray(headerSize)
            raf.seek(0)
            raf.readFully(headerBytes)
            val hdr = ByteBuffer.wrap(headerBytes).order(byteOrder)

            val phOff: Long
            val phEntSize: Int
            val phNum: Int
            val alignOffset: Int
            val is64 = eiClass == 2
            if (is64) {
                phOff = hdr.getLong(32)
                phEntSize = hdr.getShort(54).toInt() and 0xFFFF
                phNum = hdr.getShort(56).toInt() and 0xFFFF
                alignOffset = 48
            } else {
                phOff = hdr.getInt(28).toLong() and 0xFFFFFFFFL
                phEntSize = hdr.getShort(42).toInt() and 0xFFFF
                phNum = hdr.getShort(44).toInt() and 0xFFFF
                alignOffset = 28
            }

            val aligns = mutableListOf<Long>()
            val entryBuf = ByteArray(phEntSize)
            for (i in 0 until phNum) {
                val offset = phOff + i.toLong() * phEntSize.toLong()
                if (offset + phEntSize > fileLen) {
                    throw GradleException("Truncated program header $i in ${file.name}")
                }
                raf.seek(offset)
                raf.readFully(entryBuf)
                val entry = ByteBuffer.wrap(entryBuf).order(byteOrder)
                val pType = entry.getInt(0).toLong() and 0xFFFFFFFFL
                if (pType == 1L) { // PT_LOAD
                    val pAlign = if (is64) {
                        entry.getLong(alignOffset)
                    } else {
                        entry.getInt(alignOffset).toLong() and 0xFFFFFFFFL
                    }
                    aligns += pAlign
                }
            }
            return aligns
        }
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:storage"))
    implementation(project(":core:modeldelivery"))
    implementation(project(":engine:llm"))
    implementation(project(":engine:image"))
    implementation(project(":engine:document"))
    implementation(project(":domain:skills"))
    implementation(project(":feature:studio"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.mlkit.text.recognition)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
