plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

// Run `android/fetch-native.sh` once first: it downloads the checked native parts and the wake word model.
android {
    namespace = "nl.jarvis.app"
    compileSdk = 35
    defaultConfig { applicationId = "nl.jarvis.app"; minSdk = 28; targetSdk = 35; versionCode = 10018; versionName = "1.0.18" }
    signingConfigs {
        System.getenv("ANDROID_KEYSTORE")?.takeIf { it.isNotEmpty() }?.let { f -> create("release") { storeFile = file(f); storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD"); keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: "jarvis"; keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") } }
    }
    buildTypes { release { isMinifyEnabled = true; proguardFiles("../proguard-rules.pro"); signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" }; resources { excludes += listOf("META-INF/versions/*/OSGI-INF/**", "META-INF/LICENSE*", "META-INF/NOTICE*") } }
    androidResources { noCompress += "onnx" }
    lint { abortOnError = false }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.github.mwiede:jsch:2.28.9")
    implementation("org.itadaki:bzip2:0.9.1")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation(files("libs/sherpa-onnx.jar", "libs/quickjs.jar", "libs/quickjs-android.jar"))
    testImplementation("junit:junit:4.13.2")
}
