plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "com.example.netspeed"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.netspeed"
        minSdk = 26
        targetSdk = 34
        versionCode = 8
        versionName = "2.7.0"
        // ---- Cafe Bazaar one-time purchase (see README "Selling on Cafe Bazaar") ----
        // The app is FREE. The purchase unlocks Pro (one non-consumable product). Debug builds are always Pro.
        val rsa = (project.findProperty("bazaarRsaKey") as String?) ?: System.getenv("BAZAAR_RSA_KEY") ?: ""
        val sku = (project.findProperty("bazaarSku") as String?) ?: "full_version"   // product id of "Pro" in the Bazaar panel
        buildConfigField("String", "BAZAAR_RSA_KEY", "\"$rsa\"")
        buildConfigField("String", "BAZAAR_SKU", "\"$sku\"")
        // ---- "New version" notification: a small JSON file (see update.json in the repo root) ----
        // Override with -PupdateUrl=... or env UPDATE_URL; empty string turns the check off.
        val upd = (project.findProperty("updateUrl") as String?) ?: System.getenv("UPDATE_URL")
            ?: "https://raw.githubusercontent.com/ali13788731/wifi/main/update.json"
        buildConfigField("String", "UPDATE_URL", "\"$upd\"")
        // Smaller APK: keep only the app's two languages from the libraries' resources
        resourceConfigurations += listOf("en", "fa")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug { buildConfigField("boolean", "LICENSE_REQUIRED", "false") }
        release {
            buildConfigField("boolean", "LICENSE_REQUIRED", "true")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Signing: provide your own keystore via gradle.properties / CI secrets.
            val ks = System.getenv("KEYSTORE_PATH")
            if (!ks.isNullOrEmpty()) {
                signingConfig = signingConfigs.create("release") {
                    storeFile = file(ks)
                    storePassword = System.getenv("KEYSTORE_PASSWORD")
                    keyAlias = System.getenv("KEY_ALIAS")
                    keyPassword = System.getenv("KEY_PASSWORD")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    packaging { resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin", "kotlin-tooling-metadata.json") }
    testOptions { unitTests.isReturnDefaultValues = true }
}

// The Bazaar auth library: version 1.0.2 is built with an old Kotlin that Kotlin 1.9 can read (1.1.0 / master need Kotlin 2.2); keep androidx.core and the Kotlin stdlib pinned.
configurations.all {
    resolutionStrategy {
        force("androidx.core:core:1.13.1", "androidx.core:core-ktx:1.13.1")
        // keep Kotlin's standard library at the compiler's version (1.9.24); a 2.2 stdlib breaks KSP/Hilt
        force("org.jetbrains.kotlin:kotlin-stdlib:1.9.24", "org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.24",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.24", "org.jetbrains.kotlin:kotlin-stdlib-common:1.9.24")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.github.cafebazaar.Poolakey:poolakey:2.2.0")
    // Bazaar in-app login + per-user cloud storage (keeps the one-time 500 MB trial usage across reinstall)
    implementation("com.github.cafebazaar.CafeBazaarAuth:auth:1.0.2")
    implementation("androidx.lifecycle:lifecycle-process:2.8.2")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    implementation("com.google.dagger:hilt-android:2.51.1")
    ksp("com.google.dagger:hilt-android-compiler:2.51.1")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.1")
}
