import java.security.MessageDigest
import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val usbTestSlot = providers.gradleProperty("novaUsbTestSlot").orNull ?: "realitypreview"
require(usbTestSlot in setOf("realitypreview", "completionpreview")) { "Unsupported USB test slot" }
require(!providers.gradleProperty("novaUsbTestSlot").isPresent ||
    (providers.gradleProperty("novaUsbTest").isPresent && providers.gradleProperty("novaRealitySmoke").isPresent)) {
    "USB test slots require isolated Reality smoke builds"
}

val xhttpPreviewAar = providers.gradleProperty("novaXhttpPreviewAar").orNull
val xhttpPreviewSha = providers.gradleProperty("novaXhttpPreviewSha256").orNull
val xhttpPreviewRevision = when (xhttpPreviewSha) {
    "c8a9981a684cc42c8a83e3b6d3a2839f08e1d91fd8f7b27c64e73bd87ce61583" -> "1.14.3-lx.23-nova-downlink.1"
    "e7c08635ead7ed7189620ae6f2297b5a633e4101c89e6df2966af47e59d2909e" -> "1.14.3-lx.23-nova-downlink.2"
    "cc4d05b08061d072993993e7dd5d46a6d4c867897eb479bcf807e07429a39c63" -> "1.14.3-lx.23-nova-downlink.2"
    "598e070a4da697edeac316ca3739f32b9554dcf17ad475346394d5971bae7f92" -> "1.14.3-lx.23-nova-downlink.3"
    "da4379903d96aad02e72b8581a1647d020f55e4eba64c68c8444228f1503f183" -> "1.14.3-lx.23-nova-downlink.4"
    "67abf3aafeff36f5b042929d74f75fbc646aa7085a3b3bb69091874a1e70559c" -> "1.14.3-lx.23-nova-downlink.4"
    else -> "local-xhttp-sha256:$xhttpPreviewSha"
}
check((xhttpPreviewAar == null) == (xhttpPreviewSha == null)) { "Local XHTTP AAR and SHA-256 must be supplied together" }
check(xhttpPreviewAar == null || (providers.gradleProperty("novaUsbTest").isPresent &&
    providers.gradleProperty("novaRealitySmoke").isPresent && xhttpPreviewSha?.matches(Regex("[a-f0-9]{64}")) == true)) {
    "Local XHTTP cores require an isolated USB smoke build and a SHA-256 pin"
}

val realityDualSmoke = providers.gradleProperty("novaRealityDualSmoke").isPresent
require(!realityDualSmoke || (providers.gradleProperty("novaUsbTest").isPresent &&
    providers.gradleProperty("novaRealitySmoke").isPresent)) {
    "Reality dual smoke requires an isolated USB test build"
}

android {
    namespace = "com.nova.vpn.android"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    testBuildType = when {
        providers.gradleProperty("novaIdentitySmoke").isPresent -> "identitypreview"
        providers.gradleProperty("novaRealitySmoke").isPresent -> "realitypreview"
        providers.gradleProperty("novaMapSmoke").isPresent -> "maptest"
        else -> "debug"
    }

    splits {
        abi {
            isEnable = true
            reset()
            val smokeAbi = providers.gradleProperty("novaRealityAbi").orNull
            require(smokeAbi == null || (providers.gradleProperty("novaRealitySmoke").isPresent &&
                smokeAbi in setOf("arm64-v8a", "armeabi-v7a", "x86_64"))) { "novaRealityAbi is restricted to native smoke tests" }
            if (smokeAbi != null) include(smokeAbi) else include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = smokeAbi == null
        }
    }

    defaultConfig {
        applicationId = "com.nova.vpn.android"
        minSdk = 24
        targetSdk = 35
        versionCode = 93
        versionName = "0.2.91"
        manifestPlaceholders["novaAppLabel"] = "NOVA VPN"
        buildConfigField("boolean", "REALITY_PREVIEW", "false")
        buildConfigField("boolean", "REALITY_DUAL_SMOKE", realityDualSmoke.toString())
        buildConfigField("boolean", "SKIP_CORE_LOG_STREAM_FOR_USB_TEST", (providers.gradleProperty("novaUsbTest").isPresent && providers.gradleProperty("novaSkipCoreLogStream").isPresent).toString())
        buildConfigField("boolean", "XHTTP_DOWNLOAD_SUPPORTED", (xhttpPreviewAar != null).toString())
        buildConfigField("String", "LIBBOX_REVISION", if (xhttpPreviewAar == null)
            "\"1.14.3-lx.23_20f89c2f4cb3f77acaf3daa063bd857a055a5259\"" else "\"$xhttpPreviewRevision\"")
        testInstrumentationRunner = when {
            providers.gradleProperty("novaIdentitySmoke").isPresent -> "com.nova.vpn.android.IdentitySmokeRunner"
            providers.gradleProperty("novaRealitySmoke").isPresent -> "com.nova.vpn.android.RealityCoreSmokeRunner"
            providers.gradleProperty("novaMapSmoke").isPresent -> "com.nova.vpn.android.ServerMapSmokeRunner"
            else -> "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs.getByName("debug") {
        // Keep private signing files outside the public repository.
        val suppliedKey = providers.gradleProperty("novaSigningKeystore").orNull?.let { file(it) }
        val previewKey = rootProject.file("signing/debug.keystore")
        if (suppliedKey != null) {
            require(suppliedKey.isFile) { "Specified signing keystore does not exist" }
            storeFile = suppliedKey
        } else if (previewKey.isFile) storeFile = previewKey
    }

    buildTypes {
        create("claudepreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".claudepreview"
            versionNameSuffix = "-claude-preview"
            manifestPlaceholders["novaAppLabel"] = "NOVA VPN · Claude Test"
            matchingFallbacks += listOf("debug")
        }
        create("designreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".designreview"
            versionNameSuffix = "-design-preview"
            matchingFallbacks += listOf("debug")
        }
        create("optimized") {
            initWith(getByName("release"))
            isDebuggable = false
            isJniDebuggable = false
            // Production publication supplies the original external NOVA signing key.
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
        create("designpreview") {
            initWith(getByName("optimized"))
            applicationIdSuffix = ".designpreview"
            versionNameSuffix = "-design"
            matchingFallbacks += listOf("optimized", "release")
        }
        create("realitypreview") {
            initWith(getByName("optimized"))
            // Disposable USB slots permit same-UID diagnostics; ordinary builds stay non-debuggable.
            isDebuggable = providers.gradleProperty("novaUsbTest").isPresent
            applicationIdSuffix = if (providers.gradleProperty("novaUsbTest").isPresent)
                ".usbtest.$usbTestSlot" else ".realitypreview"
            versionNameSuffix = when (xhttpPreviewRevision) {
                "1.14.3-lx.23-nova-downlink.4" -> "-reality-preview.4"
                "1.14.3-lx.23-nova-downlink.3" -> "-reality-preview.3"
                else -> "-reality-preview.2"
            }
            manifestPlaceholders["novaAppLabel"] = if (providers.gradleProperty("novaUsbTest").isPresent)
                "NOVA VPN · USB ${if (usbTestSlot == "completionpreview") "TECNO" else "Test"}" else "NOVA VPN · Reality Test"
            buildConfigField("boolean", "REALITY_PREVIEW", "true")
            matchingFallbacks += listOf("optimized", "release")
        }
        create("identitypreview") {
            initWith(getByName("realitypreview"))
            applicationIdSuffix = ".identitypreview"
            versionNameSuffix = "-identity-preview.1"
            manifestPlaceholders["novaAppLabel"] = "NOVA · Identity Test"
            matchingFallbacks += listOf("realitypreview", "optimized", "release")
        }
        create("maptest") {
            initWith(getByName("optimized"))
            applicationIdSuffix = ".maptest"
            matchingFallbacks += listOf("optimized", "release")
        }
    }

    testOptions.unitTests.isIncludeAndroidResources = true
    testOptions.unitTests.all {
        val testHome = layout.buildDirectory.dir("test-home").get().asFile
        it.systemProperty("user.home", testHome.absolutePath)
        it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        it.doFirst { testHome.mkdirs() }
    }

}

// A pinned downstream is necessary: upstream libbox does not implement XHTTP.
val xhttpCore = xhttpPreviewAar?.let(::file) ?: layout.projectDirectory.file("libs/libbox-xhttp.aar").asFile
val prepareXhttpCore = tasks.register("prepareXhttpCore") {
    outputs.file(xhttpCore)
    outputs.upToDateWhen { false } // Verify cached bytes as well as downloads.
    doLast {
        val target = xhttpCore
        if (!target.exists()) {
            check(xhttpPreviewAar == null) { "Local XHTTP AAR does not exist" }
            check(!gradle.startParameter.isOffline) { "XHTTP core missing; run :app:prepareXhttpCore once without --offline" }
            target.parentFile.mkdirs()
            val temporary = File(target.path + ".download")
            try {
                URI("https://github.com/Leadaxe/sing-box-lx/releases/download/v1.14.3-lx.23/libbox-1.14.3-lx.23.aar").toURL().openStream().use { input -> temporary.outputStream().use { input.copyTo(it) } }
                temporary.copyTo(target, overwrite = false)
            } finally { temporary.delete() }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().use { input -> val buffer = ByteArray(65536); while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) } }
        check(digest.digest().joinToString("") { "%02x".format(it) } ==
            (xhttpPreviewSha ?: "d7be8b1297f68ad8bad47e5eb766f59501100b1e9377de403d9c53cd364ecef1")) { "XHTTP core checksum mismatch" }
    }
}

dependencies {
    implementation(files("libs/zxing-core-3.5.4.jar"))
    val composeBom = platform("androidx.compose:compose-bom:2025.01.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("org.json:json:20240303")

    // Android-native sing-box core (VPNService binding); not the Windows executable.
    implementation(files(xhttpCore).builtBy(prepareXhttpCore))

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}



