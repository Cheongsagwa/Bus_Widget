package com.cheon.ccbuswidget.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.cheon.ccbuswidget.BuildConfig
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.feature.settings.SettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 앱 안에서 업데이트 — GitHub Releases 의 최신 릴리스를 받아 설치한다.
 *
 * 릴리스 규칙: 태그 "v2.3.0" (version.properties 와 같은 숫자), 폰 APK 를 첨부 (이름에 wear · 워치 가 들어간 건 워치용이라 건너뜀).
 * 서명이 지금 앱과 같아야 업데이트로 설치된다 (배포용 키).
 *
 * 처음 한 번은 '출처를 알 수 없는 앱 설치' 권한이 필요하다 — 서명으로는 없앨 수 없다 (설치하는 앱에 주는 권한).
 * 안드로이드 12+ 에서는 자기 자신을 업데이트할 때 확인 창 없이 설치하도록 요청한다 (기기가 거절하면 확인 창이 뜬다).
 */
object AppUpdater {

    private const val LATEST = "https://api.github.com/repos/Cheongsagwa/Bus_Widget/releases/latest"
    private const val CHANNEL = "app_update"
    private const val NOTIFY_ID = 7301
    private const val PREFS = "app_update"
    /** 앱을 켤 때 확인은 이 간격에 한 번만 */
    private const val AUTO_CHECK_MS = 6 * 3600 * 1000L

    data class Release(val version: String, val apkUrl: String)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 새 버전이 있으면 그 릴리스, 없으면 null. 받지 못하면 예외 */
    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        val body = http.newCall(
            Request.Builder().url(LATEST)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CcBusWidget")
                .build()
        ).execute().use { res ->
            if (res.code == 404) return@withContext null // 아직 릴리스가 없음
            if (!res.isSuccessful) error("HTTP ${res.code}")
            res.body.string()
        }
        val json = JSONObject(body)
        val version = json.optString("tag_name").trimStart('v', 'V')
        val assets = json.optJSONArray("assets") ?: return@withContext null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { a ->
            val name = a.optString("name").lowercase()
            name.endsWith(".apk") && "wear" !in name && "워치" !in name
        } ?: return@withContext null
        if (newer(version, BuildConfig.VERSION_NAME)) Release(version, apk.getString("browser_download_url")) else null
    }

    /** "2.10.0" > "2.9.1" 처럼 숫자끼리 비교 */
    fun newer(candidate: String, current: String): Boolean {
        val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** 이 앱이 APK 를 설치해도 되는지 ('출처를 알 수 없는 앱' 허용) */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** 허용 화면 (이 앱 항목으로 바로) */
    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        )
    }

    /**
     * APK 를 받아 설치를 맡긴다. [onProgress] 0~1.
     * 설치 결과는 [InstallResultReceiver] 로 온다 (확인이 필요하면 그 화면을 띄운다).
     */
    suspend fun downloadAndInstall(context: Context, release: Release, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val installer = context.packageManager.packageInstaller
            // 전에 끝나지 않은 설치 세션(다운로드 중 앱 종료 · 확인 창 닫음 등)을 먼저 정리한다.
            // 안 지우면 기기에 쌓여 '최대 세션을 초과했습니다(30/30)' 로 설치가 막힌다.
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
                http.newCall(Request.Builder().url(release.apkUrl).header("User-Agent", "CcBusWidget").build())
                    .execute().use { res ->
                        if (!res.isSuccessful) error("HTTP ${res.code}")
                        val total = res.body.contentLength()
                        session.openWrite("app.apk", 0, total).use { out ->
                            res.body.byteStream().use { input ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    if (total > 0) onProgress(done.toFloat() / total)
                                }
                            }
                            session.fsync(out)
                        }
                    }
                val status = PendingIntent.getBroadcast(
                    context, sessionId,
                    Intent(context, InstallResultReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(status.intentSender)
            } catch (e: Exception) {
                session.abandon()
                throw e
            } finally {
                session.close()
            }
        }

    /**
     * 앱을 켤 때 — 6시간에 한 번 확인해서 새 버전이면 알림 (누르면 설정 화면에서 바로 설치).
     * 실패는 조용히 넘긴다.
     */
    suspend fun checkOnLaunch(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("checked_at", 0L) < AUTO_CHECK_MS) return
        val release = runCatching { check() }.getOrElse { return }
        prefs.edit { putLong("checked_at", now) }
        if (release == null || prefs.getString("notified", null) == release.version) return
        prefs.edit { putString("notified", release.version) }
        notifyNew(context, release)
    }

    private fun notifyNew(context: Context, release: Release) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "앱 업데이트", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            context, NOTIFY_ID,
            Intent(context, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_UPDATE, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching {
            nm.notify(
                NOTIFY_ID,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_bus)
                    .setContentTitle("새 버전 ${release.version}")
                    .setContentText("눌러서 업데이트")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
            )
        }
    }
}

/** 설치 결과 — 확인이 필요하면 시스템 확인 화면을 띄우고, 실패하면 알린다 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirm) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // 새 앱으로 바뀌면서 이 프로세스는 끝난다
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit // 사용자가 취소
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Toast.makeText(context, "업데이트하지 못했습니다 $msg".trim(), Toast.LENGTH_LONG).show()
            }
        }
    }
}
