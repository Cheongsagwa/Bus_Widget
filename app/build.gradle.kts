import java.util.Properties

plugins {
    id("com.android.application")
    // AGP 9 는 Kotlin 을 직접 컴파일한다 (built-in Kotlin) — org.jetbrains.kotlin.android 플러그인은 필요 없다
    id("org.jetbrains.kotlin.plugin.compose")
}

// 비밀 값은 저장소에 올라가지 않는 local.properties 에서 읽는다 (.gitignore 에 포함됨)
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localProp(name: String): String = localProps.getProperty(name, "").trim()

android {
    namespace = "com.cheon.ccbuswidget"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.cheon.ccbuswidget"
        minSdk = 26
        targetSdk = 37
        versionCode = rootProject.extra["appVersionCode"] as Int
        versionName = rootProject.extra["appVersionName"] as String  // version.properties

        // 네이버 아이디로 로그인 (developers.naver.com 에서 발급) · 즐겨찾기 동기화 서버 주소 (sync-server)
        buildConfigField("String", "NAVER_CLIENT_ID", "\"${localProp("naver.client.id")}\"")
        buildConfigField("String", "NAVER_CLIENT_SECRET", "\"${localProp("naver.client.secret")}\"")
        buildConfigField("String", "SYNC_URL", "\"${localProp("sync.url")}\"")
        // 기본 API 키 (tago.service.key · naver.map.client.id). 설정 화면에서 직접 넣은 키가 있으면 그쪽을 쓴다
        buildConfigField("String", "TAGO_SERVICE_KEY", "\"${localProp("tago.service.key")}\"")
        buildConfigField("String", "NAVER_MAP_CLIENT_ID", "\"${localProp("naver.map.client.id")}\"")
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

    // 앱은 한국어 전용 — 라이브러리(네이버 지도 · 구글 서비스 등)에 딸려 오는 수십 개 언어 문자열을 뺀다
    androidResources {
        localeFilters += listOf("ko")
    }

    packaging {
        resources {
            // 실행에 필요 없는 라이선스 · 디버그용 파일
            excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin")
        }
    }

    buildTypes {
        release {
            // 릴리스 빌드에서 안 쓰는 코드 · 리소스를 걷어내고 최적화한다 (앱 크기 ↓, 실행 속도 ↑).
            // 디버그 빌드(Android Studio 실행 버튼)에는 영향 없음.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 배포용 키로 서명 (워치 앱과 같은 키여야 폰 ↔ 워치 데이터가 오간다)
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
                ?: signingConfigs.getByName("debug")
            // 실제 폰(ARM)용 네이티브 라이브러리만 넣는다 — 네이버 지도의 에뮬레이터용(x86) 라이브러리가 빠져 크기가 크게 준다.
            // 디버그 빌드에는 적용하지 않으므로 에뮬레이터에서 ▶ 실행은 그대로 된다.
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    // 앱을 켤 때 스플래시 화면 (안드로이드 12 미만에서도 같은 모양)
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.activity:activity-compose:1.13.0")

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.0")

    // 갤럭시 워치(Wear OS 앱)로 승하차 알람 상태 보내기
    implementation("com.google.android.gms:play-services-wearable:19.0.0")

    // 네이버 지도
    implementation("com.naver.maps:map-sdk:3.23.3")
    // 네이버 아이디로 로그인 (계정 연동 · 즐겨찾기 동기화)
    // 5.12 부터 로그인 API 가 NidOAuth 로 바뀌어(기존 방식 제거 예정) 코드 이전 전까지는 5.10 에 고정한다
    implementation("com.navercorp.nid:oauth:5.10.0")
}
