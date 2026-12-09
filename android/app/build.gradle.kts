plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("dev.flutter.flutter-gradle-plugin")
}
val releaseAbis = providers.gradleProperty("target-platform")
    .orElse("android-arm,android-arm64,android-x64").get().split(',')
    .mapNotNull { mapOf("android-arm" to "armeabi-v7a", "android-arm64" to "arm64-v8a",
        "android-x64" to "x86_64")[it.trim()] }.toSet()
check(releaseAbis.isNotEmpty()) { "A supported ReadForge ABI is required" }

android {
    namespace = "com.readforge.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.readforge.app"
        minSdk = 26
        targetSdk = 35
        ndk.abiFilters.addAll(releaseAbis)
        versionCode = flutter.versionCode
        versionName = flutter.versionName
        buildConfigField("int", "READFORGE_EDITION", (flutter.versionCode / 100).coerceIn(1, 4).toString())
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
    packaging.jniLibs.useLegacyPackaging = true
    packaging.resources.excludes += setOf(
        "META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE", "META-INF/NOTICE.txt",
        "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/LICENSE.md", "META-INF/LICENSE-notice.md"
    )
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
flutter { source = "../.." }
dependencies {
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}
