plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Optional local-only input. CI and ordinary source builds contain no accessory identity.
val localAuthenticationAssets = providers.environmentVariable("DIPLAY_AUTH_ASSETS_DIR")
    .orNull?.let { file(it).canonicalFile }

// DIPLAY_CAR_PACKAGE=1 builds the debug APK as com.shihab.diplay, the package MConfig+ (plus.monjaro)
// sends its DiPlay actions to, such as "DiAuto/DiPlay карта на приборке". Otherwise it is
// com.shihab.diplay.hudtest and installs next to another DiPlay.
val carPackage = providers.environmentVariable("DIPLAY_CAR_PACKAGE").orNull == "1"

// The fork's own version, MAJOR.MINOR.BUILD: gradle.properties holds diplayVersion (MAJOR.MINOR) and the build number,
// which grows by one with every build and starts again at 0 with a new MAJOR.MINOR (DIPLAY_BUILD_NUMBER overrides
// it for one build). versionCode is MAJOR * 1_000_000 + MINOR * 10_000 + BUILD, so it grows with each build.
val forkVersion = providers.gradleProperty("diplayVersion").get().trim()
val forkVersionParts = forkVersion.split('.').map { it.toIntOrNull() }
require(forkVersionParts.size == 2 && forkVersionParts.all { it != null && it in 0..99 }) {
    "diplayVersion must be MAJOR.MINOR (0-99 each), not '$forkVersion'"
}
val buildNumber = (providers.environmentVariable("DIPLAY_BUILD_NUMBER").orNull
    ?: providers.gradleProperty("diplayBuild").get()).let { value ->
    val number = value.trim().toIntOrNull()
    require(number != null && number in 0..9999) { "The build number must be a number from 0 to 9999, not '$value'" }
    number
}
// The upstream DiPlay version this fork is based on, shown in About and the diagnostic report.
val upstreamBase = providers.gradleProperty("diplayUpstreamBase").get().trim()
// The car build updates from the fork's public releases, without a token. Other builds keep the upstream source.
val updateRepo = (providers.environmentVariable("DIPLAY_UPDATE_REPO").orNull
    ?: providers.gradleProperty("diplayUpdateRepo").get()).trim().takeIf { carPackage }.orEmpty()
// The commit a car build is made from, with "-dirty" for uncommitted tracked changes. scripts/publish-release.sh
// refuses an APK of another commit: an older build of the same version would pass every other check.
val buildCommit = if (!carPackage) "" else run {
    fun git(vararg args: String) = providers.exec {
        workingDir = rootDir
        commandLine("git", *args)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
    val head = git("rev-parse", "HEAD")
    if (!Regex("[0-9a-f]{40}").matches(head)) "unknown"
    else head + if (git("status", "--porcelain", "--untracked-files=no").isNotEmpty()) "-dirty" else ""
}

android {
    namespace = "com.shilapi.xcertplay"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.shihab.diplay"
        minSdk = 24
        targetSdk = 37
        versionCode = forkVersionParts[0]!! * 1_000_000 + forkVersionParts[1]!! * 10_000 + buildNumber
        versionName = "$forkVersion.$buildNumber"
        // Head units are ARM; x86 only runs in a PC emulator. The car build leaves it out (an ARM Mac's emulator is ARM too).
        if (carPackage) ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    packaging {
        resources {
            // BouncyCastle data DiPlay never reads: post-quantum Picnic tables (1.2 MB) and the messages of the
            // X.509 certificate path reviewer. DiPlay uses its ChaCha20, Ed25519, X25519, HKDF and ASN.1 classes.
            excludes += listOf(
                "org/bouncycastle/pqc/**",
                "org/bouncycastle/x509/CertPathReviewerMessages*.properties",
            )
        }
    }
    defaultConfig.manifestPlaceholders["diplayUpdateRepo"] = updateRepo
    defaultConfig.manifestPlaceholders["diplayUpstreamBase"] = upstreamBase
    defaultConfig.manifestPlaceholders["diplayBuildCommit"] = buildCommit


    localAuthenticationAssets?.let { sourceSets.getByName("main").assets.srcDir(it) }

    signingConfigs {
        create("release") {
            storeFile = file(
                providers.environmentVariable("ANDROID_KEYSTORE_PATH")
                    .getOrElse("missing-release-keystore.jks"),
            )
            storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").getOrElse("")
            keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").getOrElse("")
            keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").getOrElse("")
        }
    }

    buildTypes {
        debug {
            if (!carPackage) applicationIdSuffix = ".hudtest"
            // The car build replaces DiPlay in the car, so it keeps DiPlay's name; the test build installs beside it.
            manifestPlaceholders["diplayDebugLabel"] = if (carPackage) "DiPlay" else "DiPlay HUD Test"
            versionNameSuffix = if (carPackage) "-geely" else "-hud-test"
            // The car build ships through R8: it drops the unused parts of the libraries (the APK goes from about
            // 24 MB to 10). DiPlay's own code stays whole, see r8-rules.pro. Proven in the car on 2026-12-15.
            // DIPLAY_R8=0 builds without it, to tell an R8 fault from a code fault.
            if (carPackage && providers.environmentVariable("DIPLAY_R8").orNull != "0") {
                isMinifyEnabled = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "r8-rules.pro")
            }
        }
        release {
            optimization {
                enable = false
            }
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(project(":common"))
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.app.projected)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// No implicit import. Only the two explicitly selected local runtime assets are allowed.
val credentialAssets = files(android.sourceSets.flatMap { source ->
    source.assets.directories.map { directory ->
        fileTree(directory) {
            include("**/offline-mfi/**", "**/*.pk8", "**/*.p7b", "**/*.key",
                "**/*.pem", "**/*.p12", "**/*.pfx", "**/*.jks", "**/*.keystore")
        }
    }
})
val rejectBundledCredentials by tasks.registering {
    group = "verification"
    description = "Reject unexpected credential files in APK assets."
    val filesToCheck = credentialAssets
    val allowed = localAuthenticationAssets?.let { dir ->
        listOf("identity.pk8", "certificate.p7b").map { dir.resolve("offline-mfi/$it").canonicalFile }.toSet()
    } ?: emptySet()
    inputs.files(filesToCheck)
    doLast {
        check(allowed.all { it.isFile }) { "Explicit local authentication assets are incomplete" }
        val unexpected = filesToCheck.files.filter { it.canonicalFile !in allowed }
        check(unexpected.isEmpty()) { "Unexpected credential files in APK assets" }
    }
}
tasks.named("preBuild") { dependsOn(rejectBundledCredentials) }

// Car-test packages must be standalone. Keep ordinary source/CI builds identity-free.
val verifyStandaloneAuthentication by tasks.registering {
    group = "verification"
    description = "Require the explicit runtime authentication input for a standalone car-test APK."
    val directory = localAuthenticationAssets
    doLast {
        check(directory != null) {
            "Standalone car builds require DIPLAY_AUTH_ASSETS_DIR; assembleDebug alone is source-only."
        }
        check(listOf("identity.pk8", "certificate.p7b").all {
            directory.resolve("offline-mfi/$it").let { file -> file.isFile && file.length() > 0 }
        }) { "Standalone CarPlay authentication files are missing or empty" }
    }
}
tasks.named("preBuild") { mustRunAfter(verifyStandaloneAuthentication) }
tasks.register("assembleStandaloneDebug") {
    group = "build"
    description = "Build a standalone car-test APK with explicitly provisioned authentication."
    dependsOn(verifyStandaloneAuthentication, "assembleDebug")
}
