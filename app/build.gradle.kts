plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.autodj"; compileSdk = 34
    defaultConfig { applicationId = "com.autodj"; minSdk = 26; targetSdk = 34; versionCode = 11; versionName = "11.0" }
    signingConfigs { getByName("debug") {
        storeFile = file("key.p12"); storeType = "pkcs12"
        storePassword = "android"; keyAlias = "key"; keyPassword = "android"
    } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("androidx.media3:media3-exoplayer:1.4.1") }
