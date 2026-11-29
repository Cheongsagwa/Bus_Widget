plugins {
    id("com.android.application") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}

// ---- 앱 버전: 저장소 맨 위 version.properties 한 곳에서 읽어 폰 · 워치 앱이 같이 쓴다
val appVersionName: String = java.util.Properties().apply {
    file("version.properties").inputStream().use { load(it) }
}.getProperty("version").trim()
val appVersionCode: Int = appVersionName.split(".").map(String::toInt).let { (major, minor, patch) ->
    require(minor < 100 && patch < 100) { "minor · patch 는 99 까지: $appVersionName" }
    major * 10000 + minor * 100 + patch
}
extra["appVersionName"] = appVersionName
extra["appVersionCode"] = appVersionCode
