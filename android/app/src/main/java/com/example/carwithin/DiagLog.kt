package com.example.carwithin

import android.content.Context
import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 现场取证日志：把诊断信息落到 App 私有外部目录，插 USB 即可 `adb pull`，不需要任何存储权限。
 *
 * 为什么需要它：用户带着手机去车边做真机联调，现场没有电脑，会话一结束 UI 日志就没了，
 * 出问题什么都带不回来。所以日志必须在进程内自己写文件，且**不能**因为写日志影响协议栈。
 *
 * 三条硬约束（都是踩过的坑）：
 * 1. **绝不阻塞调用方**：`CarLifeLink` 的 7 个读线程都会打日志，同步写盘会把握手拖慢甚至拖崩，
 *    因此只做 `LinkedBlockingQueue.offer`，满了就丢并记账。
 * 2. **绝不抛异常**：日志失败只能 `Log.w`，业务（握手/投屏）不能因为日志挂掉。
 * 3. **绝不无限增长**：单文件 8MB 上限 + 只留最近 5 个文件，避免把用户手机塞满。
 *
 * 目录：`getExternalFilesDir("diag")`，即 `/sdcard/Android/data/<包名>/files/diag/`；
 * 外部存储不可用（未挂载/被移除）时退回应用内部目录 `filesDir/diag`。
 */
object DiagLog {
    /** 沿用现有 logcat 标签，保持「用 Android Studio 看日志」的旧习惯不变。 */
    private const val LOGCAT_TAG: String = "CarWithin"

    private const val DIR_NAME: String = "diag"

    /** 队列上限：够扛住一次握手/一次断流的突发，又不至于吃内存。 */
    private const val QUEUE_LIMIT: Int = 8192

    /** 队列空转时的等待时间；也是「不清空就刷盘」的最坏延迟上限。 */
    private const val POLL_MILLIS: Long = 150L

    /** 单文件上限 8MB。 */
    private const val MAX_BYTES: Long = 8L * 1024L * 1024L

    /** 保留最近几个日志文件。 */
    private const val KEEP_FILES: Int = 5

    /** 缓冲写盘，减少系统调用。 */
    private const val BUFFER_BYTES: Int = 64 * 1024

    /** 达到上限后写这一行就把文件封笔。 */
    private const val CAP_MESSAGE: String = "[日志已达 8MB 上限，后续不再落盘]"

    /** 幂等保护：任何线程重复调用 [init] 都只是空转。 */
    @Volatile
    private var ready = false

    @Volatile
    private var directory: File? = null

    @Volatile
    private var file: File? = null

    @Volatile
    private var stream: BufferedOutputStream? = null

    /** 是否已封笔（达到 8MB 或写盘不可恢复地失败）。 */
    @Volatile
    private var capped = false

    /** 已写入字节数，只由写盘线程和 [init] 修改。 */
    private var written = 0L

    /** 因队列满而丢弃的行数，事后据此判断「日志是否被压丢」。 */
    private val dropped = AtomicLong()

    private val queue = LinkedBlockingQueue<String>(QUEUE_LIMIT)

    /** 单线程写盘：日志顺序即事件顺序，且完全不占用调用方线程。 */
    private val writer = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "DiagLog") }

    /** 每行时间戳；`SimpleDateFormat` 非线程安全，用 ThreadLocal 免锁。 */
    private val clock = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat(DiagLogPolicy.TIME_PATTERN, Locale.US)
    }

    /**
     * 初始化日志目录与本次进程的日志文件；重复调用安全。
     *
     * 应在进程里最早的位置调用（[ProjectionService.onCreate]），这样握手阶段的日志也能落盘。
     */
    @Synchronized
    fun init(context: Context) {
        if (ready) return
        // 先置位再干活：即使下面某步抛异常也不反复重试，避免错误刷屏。
        ready = true
        try {
            val dir = context.getExternalFilesDir(DIR_NAME) ?: File(context.filesDir, DIR_NAME)
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
                Log.w(LOGCAT_TAG, "诊断日志目录不可用：" + dir.absolutePath)
                return
            }
            directory = dir
            // 每个进程一个文件：现场多次连接/重连都能分开看。
            val name = DiagLogPolicy.FILE_PREFIX +
                SimpleDateFormat(DiagLogPolicy.NAME_PATTERN, Locale.US).format(Date()) +
                DiagLogPolicy.FILE_SUFFIX
            val target = File(dir, name)
            file = target
            written = target.length()
            stream = BufferedOutputStream(FileOutputStream(target, true), BUFFER_BYTES)
            prune(dir, target)
            writer.execute { pump() }
            log("DIAG", "诊断日志文件 " + name + " · 单文件上限 8MB · 保留最近 " + KEEP_FILES + " 个")
        } catch (error: Exception) {
            Log.w(LOGCAT_TAG, "诊断日志初始化失败：" + error)
        }
    }

    /**
     * 写一条诊断日志：只做入队，绝不阻塞、绝不抛异常。
     *
     * [tag] 用短语区分来源（`CARWITH` 业务、`CARLIFE` 协议栈、`VIDEO` 视频心跳、`HOST` 宿主拉起），
     * 事后按 tag grep 就能把一条链路单独抽出来。
     */
    fun log(tag: String, message: String) {
        if (message.isBlank()) return
        // 先镜像 logcat，保持既有 `adb logcat -s CarWithin` 的用法。
        Log.i(LOGCAT_TAG, message)
        if (!ready) return
        val line = try {
            DiagLogPolicy.format(
                clock.get()?.format(Date()).orEmpty(),
                Thread.currentThread().name,
                tag,
                message,
            )
        } catch (error: Exception) {
            Log.w(LOGCAT_TAG, "诊断日志格式化失败：" + error)
            return
        }
        if (!queue.offer(line)) {
            // 队列满：丢弃但记账。宁可丢日志，也不能让协议线程等在这里。
            dropped.incrementAndGet()
        }
    }

    /** 本次进程正在写的文件；未初始化或文件被移除时为 null。 */
    fun currentFile(): File? = file?.takeIf { it.isFile }

    /** 目录下所有日志文件，按文件名（即时间）升序。 */
    fun allFiles(): List<File> {
        val dir = directory ?: return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        return children
            .filter { it.isFile && DiagLogPolicy.isLogFile(it.name) }
            .sortedBy { it.name }
    }

    /** 日志目录的绝对路径；未初始化时为 null。UI 用它告诉用户文件在哪。 */
    fun directoryPath(): String? = directory?.absolutePath

    /** 被队列丢掉的日志行数。 */
    fun droppedLines(): Long = dropped.get()

    /** 是否已封笔（达到 8MB 上限）。 */
    fun isCapped(): Boolean = capped

    /**
     * 把缓冲区刷到磁盘。
     *
     * 导出/分享前调用：写盘线程是异步的，虽然空闲 150ms 内就会自动刷，但导出是同步读文件，
     * 不能靠运气。与写盘线程串行（同一个对象锁），开销只是一次 flush。
     */
    fun flushNow() {
        flushQuietly()
    }

    /** 写盘线程主循环：批量取、批量写、写完立刻刷，空闲时不占 CPU。 */
    private fun pump() {
        while (true) {
            val first = try {
                queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (interrupted: InterruptedException) {
                return
            } ?: continue
            writeLine(first)
            // 顺手把已经排队的都取出来，减少 flush 次数。
            while (true) {
                val next = queue.poll() ?: break
                writeLine(next)
            }
            flushQuietly()
        }
    }

    /**
     * 追加一行；超过上限时写一行封笔说明后停止。
     *
     * 加锁是为了与 [flushNow] 互斥：`BufferedOutputStream` 不是线程安全的。
     */
    @Synchronized
    private fun writeLine(line: String) {
        if (capped) return
        val out = stream ?: return
        try {
            if (written >= MAX_BYTES) {
                out.write((CAP_MESSAGE + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                capped = true
                Log.w(LOGCAT_TAG, CAP_MESSAGE)
                return
            }
            val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
            out.write(bytes)
            written += bytes.size
        } catch (error: Exception) {
            // 磁盘满/权限被撤/外部存储被卸载：封笔，但绝不往外抛。
            capped = true
            Log.w(LOGCAT_TAG, "诊断日志写入失败，后续不再落盘：" + error)
        }
    }

    @Synchronized
    private fun flushQuietly() {
        try {
            stream?.flush()
        } catch (error: Exception) {
            Log.w(LOGCAT_TAG, "诊断日志刷盘失败：" + error)
        }
    }

    /**
     * 启动时清理：只保留最近 [KEEP_FILES] 个文件（含刚新建的那个）。
     *
     * 新文件名的时间戳一定最大，所以按文件名排序后它天然在末尾，不会被删掉。
     */
    private fun prune(dir: File, current: File) {
        try {
            val names = dir.list()?.toList() ?: emptyList()
            val expired = DiagLogPolicy.pruneTargets(names, KEEP_FILES)
            expired.forEach { name ->
                val victim = File(dir, name)
                if (victim.absolutePath == current.absolutePath) return@forEach
                if (!victim.delete()) Log.w(LOGCAT_TAG, "旧诊断日志删除失败：" + name)
            }
        } catch (error: Exception) {
            Log.w(LOGCAT_TAG, "诊断日志清理失败：" + error)
        }
    }
}
