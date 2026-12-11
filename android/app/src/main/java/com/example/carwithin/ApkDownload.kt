package com.example.carwithin

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内更新：DownloadManager 落盘 → sha256 校验 → 拉起系统安装器。
 *
 * 为什么不用浏览器：MIUI 会把 APK 链接劫持到应用商店，用户下到的往往不是本仓库的包。
 *
 * 三条纪律：
 *  1. 回调统一投递到主线程（直接弹 Toast）——后台线程弹 Toast 会直接崩；
 *  2. 同一时刻只允许一个下载任务（连点不重复入队、不重复起轮询线程）；
 *  3. 轮询有总超时，下载卡住不会留下常驻线程。
 *
 * 只持有 applicationContext，不捕获 Activity：下载可能持续 10 分钟，Activity 转屏/退出
 * 不该被它拖住。
 *
 * 清单没给 sha256 时不走这里（由调用方退化成打开发布页），避免装来历不明的包。
 */
internal object ApkDownload {

    private const val POLL_MS = 800L
    private const val TIMEOUT_MS = 10 * 60 * 1000L

    private val busy = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    fun start(context: Context, update: AndroidUpdates.Update) {
        val app = context.applicationContext
        fun post(message: String) = main.post {
            android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_SHORT).show()
        }
        val digest = update.sha256
        if (digest.isNullOrBlank()) {
            post("这次发布没有 sha256 校验值，为安全起见请到发布页手动下载")
            return
        }
        if (!busy.compareAndSet(false, true)) {
            post("已经在下载了，等它完成")
            return
        }

        val name = "CarWithin-" + update.version + ".apk"
        val request = DownloadManager.Request(Uri.parse(update.download))
            .setTitle("CarWithin " + update.version)
            .setDescription("Android 更新安装包")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, name)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
        val manager = app.getSystemService(DownloadManager::class.java)
        if (manager == null) {
            busy.set(false)
            post("系统没有下载服务，无法应用内更新")
            return
        }
        val id = runCatching { manager.enqueue(request) }.getOrElse {
            busy.set(false)
            post("创建下载任务失败：" + (it.message ?: it.javaClass.simpleName))
            return
        }
        post("开始下载 " + update.version + "：" + name)

        Thread({
            try {
                val deadline = System.currentTimeMillis() + TIMEOUT_MS
                while (System.currentTimeMillis() < deadline) {
                    try {
                        Thread.sleep(POLL_MS)
                    } catch (interrupted: InterruptedException) {
                        return@Thread
                    }
                    when (status(manager, id)) {
                        null -> {
                            post("无法读取下载状态，请到发布页手动下载")
                            return@Thread
                        }

                        DownloadManager.STATUS_FAILED -> {
                            post("下载失败，请稍后重试（可用浏览器下载兜底）")
                            return@Thread
                        }

                        DownloadManager.STATUS_SUCCESSFUL -> {
                            val local = localFile(manager, id)
                            if (local == null || !local.isFile) {
                                post("下载完成但找不到安装包文件")
                                return@Thread
                            }
                            if (!sha256(local).equals(digest, ignoreCase = true)) {
                                local.delete()
                                post("安装包校验失败，已删除（sha256 不匹配）")
                                return@Thread
                            }
                            post("安装包校验通过，拉起系统安装器")
                            install(app, manager, id) { message -> post(message) }
                            return@Thread
                        }
                    }
                }
                post("下载超时，请检查网络后在发布页手动下载")
            } finally {
                busy.set(false)
            }
        }, "apk-download").start()
    }

    private fun install(context: Context, manager: DownloadManager, id: Long, post: (String) -> Unit) {
        val uri = manager.getUriForDownloadedFile(id)
        if (uri == null) {
            post("安装器拿不到文件 URI")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            post("拉起安装器失败：请到系统设置「安装未知应用」里允许 CarWithin 后重试")
        }
    }

    private fun status(manager: DownloadManager, id: Long): Int? = runCatching {
        manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        }
    }.getOrNull()

    private fun localFile(manager: DownloadManager, id: Long): File? = runCatching {
        manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val raw = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
            Uri.parse(raw).path?.let(::File)
        }
    }.getOrNull()

    private fun sha256(file: File): String = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")
}
