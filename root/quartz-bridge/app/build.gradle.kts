import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.quartz.bridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.quartz.bridge"
        minSdk = 31
        targetSdk = 36
        versionCode = 6
        versionName = "0.3.0"
    }

    buildFeatures.buildConfig = true

    // Installed copies are always this build: code that runs in Android's own processes must not
    // come from a debuggable app.
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions.unitTests.isIncludeAndroidResources = true

    // Vector finds the module through META-INF/xposed.
    packaging.resources.merges += "META-INF/xposed/*"
}

kotlin.compilerOptions.jvmTarget.set(JvmTarget.JVM_17)

dependencies {
    compileOnly("io.github.libxposed:api:101.0.0")
    testImplementation("io.github.libxposed:api:101.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
}
