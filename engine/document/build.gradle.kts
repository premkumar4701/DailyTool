import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
}

val pdfiumProps = Properties().apply {
    rootProject.file("gradle/pdfium.properties").inputStream().use { load(it) }
}

abstract class VerifyPdfiumChecksumTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pdfiumSo: RegularFileProperty

    @get:Input
    abstract val expectedSha256: Property<String>

    @get:Input
    abstract val pdfiumVersion: Property<String>

    @get:Input
    abstract val pdfiumTag: Property<String>

    @get:Input
    abstract val archiveUrl: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val file = pdfiumSo.get().asFile
        if (!file.isFile) {
            throw GradleException(
                "PDFium library missing at ${file.absolutePath}. " +
                    "See gradle/pdfium.properties (${pdfiumTag.get()} / ${archiveUrl.get()})."
            )
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        val expected = expectedSha256.get().trim().lowercase()
        if (actual != expected) {
            throw GradleException(
                "PDFium SHA-256 mismatch for ${file.name} (expected ${pdfiumTag.get()} / ${pdfiumVersion.get()}):\n" +
                    "  expected: $expected\n" +
                    "  actual:   $actual\n" +
                    "Update gradle/pdfium.properties if this was an intentional bump (${archiveUrl.get()})."
            )
        }
        val out = reportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText("PASS: ${file.name} (${pdfiumTag.get()} / ${pdfiumVersion.get()}) sha256=$actual\n")
    }
}

val verifyPdfiumChecksum = tasks.register<VerifyPdfiumChecksumTask>("verifyPdfiumChecksum") {
    pdfiumSo.set(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libpdfium.so"))
    expectedSha256.set(pdfiumProps.getProperty("soSha256"))
    pdfiumVersion.set(pdfiumProps.getProperty("version"))
    pdfiumTag.set(pdfiumProps.getProperty("tag"))
    archiveUrl.set(pdfiumProps.getProperty("archiveUrl"))
    reportFile.set(layout.buildDirectory.file("reports/pdfium/checksum-check.txt"))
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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.named("preBuild") {
    dependsOn(verifyPdfiumChecksum)
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:storage"))
    implementation(libs.mlkit.text.recognition)
    testImplementation(libs.junit)
    testImplementation(libs.kxml2)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
