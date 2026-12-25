plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    // Compressed dex keeps the APK small enough to send to a phone.
    packaging { dex { useLegacyPackaging = true } }
    namespace = "com.kaiec.videoapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kaiec.videoapp"
        minSdk = 29
        targetSdk = 36
        versionCode = 21
        versionName = "0.1.0"
        // -PsideBySide: test build that can be installed next to the Play version
        if (project.hasProperty("sideBySide")) applicationIdSuffix = ".test"
    }
    // The licence texts of the fonts, shown in the app
    sourceSets["main"].assets.srcDir("../lizenzen")

    // Upload key credentials live outside the repo in ~/.gradle/gradle.properties:
    //   SNYDA_UPLOAD_STORE_FILE, SNYDA_UPLOAD_STORE_PASSWORD, SNYDA_UPLOAD_KEY_ALIAS, SNYDA_UPLOAD_KEY_PASSWORD
    fun upload(name: String) = providers.gradleProperty("SNYDA_UPLOAD_$name").orNull
    val hasUploadKey = upload("STORE_FILE")?.let { file(it).exists() } == true
    if (hasUploadKey) signingConfigs.create("release") {
        storeFile = file(upload("STORE_FILE")!!); storePassword = upload("STORE_PASSWORD")
        keyAlias = upload("KEY_ALIAS"); keyPassword = upload("KEY_PASSWORD")
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (hasUploadKey) "release" else "debug")
        }
        // For testing the shrunk code, see src/probe
        create("probe") { initWith(getByName("release")); signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.all { it.maxParallelForks = 2; it.maxHeapSize = "2g"; it.systemProperty("java.util.concurrent.ForkJoinPool.common.parallelism", "4") } }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")

    val media3 = "1.11.2"
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")

    val camerax = "1.5.1"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.camera:camera-video:$camerax")

    // QR codes, works offline
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // android.jar only has stubs
}
