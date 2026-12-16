plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseStoreFile = rootProject.file("build/release-keystore.p12")
val releaseStorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull

val hasReleaseSigning = listOf(
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

val releaseTaskRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}

if (releaseTaskRequested && !hasReleaseSigning) {
    throw GradleException(
        "Release signing secrets are missing. Set ANDROID_KEYSTORE_PASSWORD, " +
            "ANDROID_KEY_ALIAS and ANDROID_KEY_PASSWORD."
    )
}

if (releaseTaskRequested && !releaseStoreFile.isFile) {
    throw GradleException("Release keystore was not found at: ${releaseStoreFile.absolutePath}")
}

android {
    namespace = "com.example.byokchat"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.byokchat"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        // ABIs the native adblock engine is built for
        // (rust/adblock-jni via tools/build-native.sh).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    // One APK per ABI plus a universal APK, so a phone only carries
    // its own copy of the native engine instead of all three.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // kotlinx-coroutines-debug shades byte-buddy into its jar, so
            // the debug jar and the byte-buddy jars ship identical
            // resources that collide at mergeReleaseJavaResource. The
            // Windows attach DLLs and the Maven/license metadata are
            // useless on Android, so exclude them all at once.
            excludes += setOf(
                "win32-x86/attach_hotspot_windows.dll",
                "win32-x86-64/attach_hotspot_windows.dll",
                "META-INF/licenses/ASM",
                "META-INF/maven/net.bytebuddy/byte-buddy/pom.properties",
                "META-INF/maven/net.bytebuddy/byte-buddy/pom.xml",
                "META-INF/maven/net.bytebuddy/byte-buddy-dep/pom.properties",
                "META-INF/maven/net.bytebuddy/byte-buddy-dep/pom.xml",
                "META-INF/maven/net.bytebuddy/byte-buddy-agent/pom.properties",
                "META-INF/maven/net.bytebuddy/byte-buddy-agent/pom.xml",
                "META-INF/versions/9/module-info.class",
            )
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.compose.icons.extended)
    implementation(libs.material)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.documentfile)
    // js.run (09/12/2026): A2 JavaScriptEngine — chạy code JS của AI trong
    // tiến trình sandbox riêng, không dùng WebView.
    implementation(libs.androidx.javascriptengine)
    implementation(libs.androidx.webkit)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.coroutines.android)
    // Coroutine dump in Diagnostics (16/11/2026): shows where a parked coroutine is suspended.
    implementation(libs.coroutines.debug)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)

    // YouTube tools: subtitles / audio-video streams / downloads only.
    // Search and comments go through the official YouTube Data API v3.
    implementation(libs.newpipe.extractor)
    // NewPipeExtractor needs core library desugaring below minSdk 33.
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.markwon.core)
    implementation(libs.markwon.strikethrough)
    implementation(libs.markwon.tables)
    implementation(libs.markwon.tasklist)
    implementation(libs.markwon.linkify)
    implementation(libs.markwon.latex)
    implementation(libs.markwon.inline.parser)

    testImplementation(libs.junit)
}

// Native adblock engine (adblock-rust via rust/adblock-jni).
// CI builds it with tools/build-native.sh before Gradle runs and
// passes -Ptov.requireNative=true for the release build, so a
// missing .so fails loudly instead of shipping an APK that silently
// stops blocking. Local builds without Rust/cargo-ndk still work:
// unit tests run, and the app falls back to no native blocking.
val nativeAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val requireNative = providers.gradleProperty("tov.requireNative")
    .map { it.toBoolean() }.getOrElse(false)

tasks.register<Exec>("buildNativeAdblock") {
    description = "Build libtov_adblock.so for all ABIs (needs Rust + cargo-ndk + NDK)"
    group = "build"
    workingDir = rootProject.projectDir
    commandLine("bash", "tools/build-native.sh")
    outputs.dir(project.layout.projectDirectory.dir("src/main/jniLibs").asFile)
}

tasks.configureEach {
    if (name.startsWith("assemble") || name.startsWith("bundle")) {
        doFirst {
            val missing = nativeAbis.filter { abi ->
                !layout.projectDirectory
                    .file("src/main/jniLibs/$abi/libtov_adblock.so")
                    .asFile.isFile
            }
            if (missing.isNotEmpty()) {
                val message = "Native adblock library missing for $missing. " +
                    "Run ./tools/build-native.sh (needs Rust + cargo-ndk + NDK)."
                if (requireNative) throw GradleException(message)
                logger.warn("WARNING: $message Building without native blocking.")
            }
        }
    }
}
