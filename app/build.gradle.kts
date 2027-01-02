plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val previewStorePath = providers.gradleProperty("repodeck.storeFile").orNull
    ?: System.getenv("REPODECK_KEYSTORE_FILE")
    ?: "${System.getProperty("user.home")}/.android/repodeck-preview.jks"
val previewStoreFile = file(previewStorePath)
val previewStorePassword = providers.gradleProperty("repodeck.storePassword").orNull
    ?: System.getenv("REPODECK_KEYSTORE_PASSWORD")
val previewKeyAlias = providers.gradleProperty("repodeck.keyAlias").orNull
    ?: System.getenv("REPODECK_KEY_ALIAS") ?: "repodeck"
val previewKeyPassword = providers.gradleProperty("repodeck.keyPassword").orNull
    ?: System.getenv("REPODECK_KEY_PASSWORD")

android {
    namespace = "com.congduan.repodeck"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.congduan.repodeck"
        minSdk = 26
        targetSdk = 35
        versionCode = 23
        versionName = "0.18.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    signingConfigs {
        if (previewStoreFile.exists() && !previewStorePassword.isNullOrBlank() && !previewKeyPassword.isNullOrBlank()) {
            create("preview") {
                storeFile = previewStoreFile
                storePassword = previewStorePassword
                keyAlias = previewKeyAlias
                keyPassword = previewKeyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("preview") ?: signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
