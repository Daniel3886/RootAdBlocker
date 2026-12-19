plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release workflow sets these from the tag and from repository secrets.
// None of them are set on pull requests, so those builds never see the key.
fun env(name: String): String? = providers.environmentVariable(name).orNull

val keystore = env("RAB_KEYSTORE_FILE")
val onCi = env("CI") == "true"

// The tag without its "v", e.g. 0.3.0. Android only installs an update with a
// higher versionCode, so 0.3.0 becomes 3000 and 1.2.10 becomes 1002010.
val releaseVersion = env("RAB_VERSION")
val releaseVersionCode = releaseVersion?.let { version ->
    val match = requireNotNull(Regex("""(\d+)\.(\d{1,3})\.(\d{1,3})""").matchEntire(version)) {
        "RAB_VERSION must look like 1.2.3, not $version"
    }
    val (major, minor, patch) = match.destructured
    major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()
}

android {
    namespace = "io.github.daniel3886.rootadblocker"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.daniel3886.rootadblocker"
        minSdk = 25
        targetSdk = 34
        versionCode = releaseVersionCode ?: 1
        versionName = releaseVersion ?: "dev"
    }

    signingConfigs {
        create("release") {
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = env("RAB_KEYSTORE_PASSWORD")
                keyAlias = env("RAB_KEY_ALIAS")
                keyPassword = env("RAB_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Every release must be signed with the same key, or it can't
            // install over the last one. On CI a missing key fails the build
            // (SigningConfig "release" is missing required property
            // "storeFile") instead of falling back to the debug key. Local
            // builds without it still use the debug key.
            signingConfig = signingConfigs.getByName(if (keystore != null || onCi) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        // scripts/migrate.sh, the same file the README runs from a clone.
        getByName("main").assets.srcDir(rootDir.resolve("../scripts"))
    }

    buildFeatures {
        viewBinding = true
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("com.github.topjohnwu.libsu:core:6.0.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.fragment:fragment-ktx:1.8.8")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.13.4")
}
