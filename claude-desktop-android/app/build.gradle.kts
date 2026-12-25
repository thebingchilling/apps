plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    // One shared debug key, so every build installs over the last one. It is public: it proves nothing about who built an APK, so the workflow adds a private one.
    signingConfigs { getByName("debug") { storeFile = file("debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
    namespace = "dev.deskcompat"; compileSdk = 36
    defaultConfig {
        applicationId = "dev.deskcompat"; minSdk = 28; versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1; versionName = "0.1"
        // API 28 is deliberate: from 29 on, Android forbids running programs an app has downloaded
        // (Node, git, Claude Code). It also means this app is sideload-only.
        targetSdk = 28
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    // A debuggable app runs slower and lets a computer with USB debugging read its data. This one needs neither.
    buildTypes { getByName("debug") { isDebuggable = false } }
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" } }
    androidResources { noCompress += listOf("js", "sh") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    lint { disable += listOf("ExpiredTargetSdkVersion", "SetJavaScriptEnabled"); abortOnError = false }
    sourceSets["debug"].res.srcDir("src/icon/res") // Claude's icon from tools/fetch-icon.sh; without it, a plain stand-in
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("cda-assets"))
}
// The scripts live once, in /runtime and /device, and are copied into the APK.
val cdaAssets by tasks.registering(Sync::class) {
    into(layout.buildDirectory.dir("cda-assets/cda")); from(rootProject.file("device")); from(rootProject.file("runtime")) { into("runtime") }
}
tasks.named("preBuild") { dependsOn(cdaAssets) }
dependencies { implementation("androidx.webkit:webkit:1.14.0"); implementation("androidx.core:core:1.13.1"); testImplementation("junit:junit:4.13.2"); testImplementation("org.json:json:20250517") }
