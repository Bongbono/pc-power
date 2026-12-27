import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val signing = Properties().apply { rootProject.file("signing/signing.properties").takeIf { it.exists() }?.reader()?.use(::load) }

android {
    namespace = "app.pcpower"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.pcpower"
        minSdk = 29
        targetSdk = 34
        versionCode = (findProperty("appCode") as String?)?.toInt() ?: 16
        versionName = findProperty("appVersion") as String? ?: "1.0.1"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    if (signing.isNotEmpty()) signingConfigs.create("release") {
        storeFile = rootProject.file("signing/pc-power.p12")
        storeType = "PKCS12"
        storePassword = signing.getProperty("password")
        keyAlias = "pc-power"
        keyPassword = signing.getProperty("password")
    }
    sourceSets["main"].assets.srcDirs("../../i18n", "../../shared") // PC 프로그램과 함께 쓰는 번역과 업데이트 주소
    testOptions.unitTests.isIncludeAndroidResources = true
    packaging { jniLibs.useLegacyPackaging = true } // 설치 파일을 작게 한다.
    buildTypes { getByName("release") { signingConfig = signingConfigs.findByName("release") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":core"))
    implementation(files("libs/tailnet.aar")) // tailnet/build.sh로 만든다.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
