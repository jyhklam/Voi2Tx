import java.io.File
import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Release signing comes only from environment variables set by the protected release
// workflow (or by the developer locally). No keystore or password is ever committed.
val releaseKeystore: String? = System.getenv("VOI2TX_KEYSTORE_FILE")

android {
    namespace = "com.jyhklam.voi2tx"
    compileSdk = 35

    defaultConfig {
        // Production application ID, fixed from v1.0.0. Never change it: Android would treat the app as a
        // different app, and installed copies could no longer be updated (their data would not carry over).
        applicationId = "com.jyhklam.voi2tx"
        minSdk = 26
        targetSdk = 35
        // versionCode must increase with every release that users install.
        versionCode = 18
        versionName = "1.1.1"

        // On-device speech-to-text (whisper.cpp) is built for 64-bit ARM phones only.
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                // 16 KB page alignment: required by newer Android devices and Google Play for native code.
                arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    // Pinned NDK; the GitHub Ubuntu runner image ships it preinstalled.
    ndkVersion = "27.3.13750724"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("VOI2TX_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("VOI2TX_KEY_ALIAS")
                keyPassword = System.getenv("VOI2TX_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Separate app ID so a development build never touches the real app's data.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        jniLibs {
            // Compressed in the APK (unpacked at install): keeps the GitHub download about 10 MB
            // smaller now that onnxruntime is included.
            useLegacyPackaging = true
            // From the sherpa-onnx AAR only libonnxruntime.so and libsherpa-onnx-jni.so are used.
            excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
    }
    testOptions {
        // Repository and migration tests run on the JVM with Robolectric (no emulator needed).
        unitTests.isIncludeAndroidResources = true
    }
    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = false
        // Versions are pinned on purpose (see gradle/libs.versions.toml); upgrades are deliberate steps.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
        // targetSdk 35 (Android 15) is deliberate: it is the newest API level AGP 8.7.3 supports and
        // what the test phone runs. Raise it together with AGP, after testing on a device.
        disable += "OldTargetApi"
        // Native speech-to-text is built for arm64 phones only (the target devices). On x86 devices,
        // such as Chromebooks, the app installs and works, with on-device transcription shown as unavailable.
        disable += "ChromeOsAbiSupport"
    }
}

// Robolectric's Android runtime jars are resolved by Gradle (cached and retried like any other
// dependency) and handed to Robolectric in offline mode, so tests never download at run time.
// Robolectric 4.14 runs SDK 34 and 35; keep these in step when Robolectric is updated.
// One configuration per jar: both are versions of the same module, and Gradle would otherwise keep only the newest.
val robolectricRuntime = listOf("14-robolectric-10818077-i7", "15-robolectric-12650502-i7").map { version ->
    configurations.create("robolectricAndroid${version.substringBefore('-')}") { isTransitive = false }.also {
        dependencies.add(it.name, "org.robolectric:android-all-instrumented:$version")
    }
}
val robolectricJars = layout.buildDirectory.dir("robolectric-jars")
val copyRobolectricJars by tasks.registering(Sync::class) {
    from(robolectricRuntime)
    into(robolectricJars)
}
tasks.withType<Test>().configureEach {
    dependsOn(copyRobolectricJars)
    inputs.files(robolectricRuntime).withPropertyName("robolectricJars").withNormalizer(ClasspathNormalizer::class.java)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricJars.get().asFile.absolutePath)
    // Lets layout tests render real pixels; screenshots are written only if VOI2TX_SCREENSHOT_DIR is set.
    systemProperty("robolectric.pixelCopyRenderMode", "hardware")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// sherpa-onnx (Apache 2.0, k2-fsa) for speaker separation. The release AAR is downloaded once into
// build/ and checked against a pinned SHA-256; it is never committed. Only the two arm64 libraries
// the app uses are packaged (see packaging below).
val sherpaVersion = "1.13.8"
val sherpaSha256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
val sherpaAar = layout.buildDirectory.file("sherpa/sherpa-onnx-$sherpaVersion.aar")
val downloadSherpa by tasks.registering {
    val out = sherpaAar
    outputs.file(out)
    doLast {
        val file = out.get().asFile
        fun sha(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            return md.digest().joinToString("") { b -> String.format("%02x", b) }
        }
        if (file.exists() && sha(file) == sherpaSha256) return@doLast
        file.parentFile.mkdirs()
        val part = File(file.path + ".part")
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
        var lastError: Exception? = null
        for (attempt in 1..4) {
            try {
                URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
                lastError = null
                break
            } catch (e: Exception) {
                lastError = e
                Thread.sleep(2000L * attempt)
            }
        }
        lastError?.let { throw GradleException("Could not download sherpa-onnx: ${it.message}", it) }
        val got = sha(part)
        if (got != sherpaSha256) {
            part.delete()
            throw GradleException("sherpa-onnx AAR checksum mismatch: $got")
        }
        if (!part.renameTo(file)) throw GradleException("Could not move the sherpa-onnx AAR into place")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(project(":llm"))
    implementation(files(sherpaAar).builtBy(downloadSherpa))
    ksp(libs.androidx.room.compiler)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
