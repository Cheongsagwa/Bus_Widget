import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 폰 앱과 같은 배포용 서명 키를 local.properties 에서 읽는다
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localProp(name: String): String = localProps.getProperty(name, "").trim()

android {
    // 코드 패키지는 따로 두지만, 폰 앱과 applicationId · 서명 키가 같아야 워치와 폰이 서로를 찾는다
    namespace = "com.cheon.ccbuswidget.wear"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.cheon.ccbuswidget"
        // Wear OS 3 (갤럭시 워치4) 이상
        minSdk = 30
        targetSdk = 36
        versionCode = rootProject.extra["appVersionCode"] as Int
        versionName = rootProject.extra["appVersionName"] as String  // version.properties
    }

    // 배포용 서명 키 — local.properties 의 release.* 값으로 서명한다 (키 파일 · 비밀번호는 저장소에 올리지 않음).
    // 값이 없으면 디버그 키로 대신 서명한다.
    signingConfigs {
        create("release") {
            val file = localProp("release.store.file")
            if (file.isNotEmpty() && rootProject.file(file).exists()) {
                storeFile = rootProject.file(file)
                storePassword = localProp("release.store.password")
                keyAlias = localProp("release.key.alias")
                keyPassword = localProp("release.key.password")
            }
        }
    }

    androidResources {
        localeFilters += listOf("ko")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // 폰 앱과 같은 키로 서명 (서명이 다르면 폰 ↔ 워치 데이터가 오가지 않는다)
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
                ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    // play-services 가 옛 Fragment(1.1)를 끌어와 권한 요청(ActivityResult)이 깨질 수 있어 최신으로 올린다
    implementation("androidx.fragment:fragment:1.8.9")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")

    // 폰 ↔ 워치 데이터
    implementation("com.google.android.gms:play-services-wearable:19.0.0")

    // 화면 (Compose for Wear OS)
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.wear.compose:compose-material3:1.5.0")
    implementation("androidx.wear.compose:compose-foundation:1.5.0")

    // 진행 중 활동 (워치 화면 아래 · 최근 앱의 버스 아이콘)
    implementation("androidx.wear:wear-ongoing:1.0.0")

    // 타일
    implementation("androidx.wear.tiles:tiles:1.5.0")
    implementation("androidx.wear.protolayout:protolayout:1.3.0")
    implementation("androidx.concurrent:concurrent-futures:1.2.0")

    // 워치 페이스 컴플리케이션
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
}
