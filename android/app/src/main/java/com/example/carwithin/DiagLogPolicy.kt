package com.example.carwithin

/**
 * 诊断日志的「纯规则」：行格式、文件名判定、保留策略。
 *
 * 为什么要单独一个文件：`DiagLog` 本身要用 `Context` / `android.util.Log`，在 JVM 单测里跑不起来；
 * 把不需要 Android 的部分拆出来，落盘格式和保留策略就能被单测钉住（见 `DiagLogPolicyTest`）。
 * 这里不许出现任何 Android 类型。
 */
internal object DiagLogPolicy {
    /** 日志文件固定前缀，保留策略按这个名字筛选，别在别处再写一遍。 */
    const val FILE_PREFIX: String = "diag-"

    /** 日志文件固定后缀。 */
    const val FILE_SUFFIX: String = ".log"

    /** 新建文件名的时刻格式（按文件名排序即按时间排序）。 */
    const val NAME_PATTERN: String = "yyyyMMdd-HHmmss"

    /** 每行的时间戳格式。 */
    const val TIME_PATTERN: String = "MM-dd HH:mm:ss.SSS"

    /**
     * 拼一行日志：`MM-dd HH:mm:ss.SSS [线程名] TAG | message`。
     *
     * 消息里的换行会被压成空格：一行日志必须是磁盘上的一行，否则 `adb shell cat` 看不出行边界，
     * 事后也没法按行 grep。
     */
    fun format(time: String, thread: String, tag: String, message: String): String {
        val singleLine = message.replace('\r', ' ').replace('\n', ' ')
        return "$time [$thread] $tag | $singleLine"
    }

    /** 该文件名是否是本模块产生的日志文件。 */
    fun isLogFile(name: String): Boolean =
        name.startsWith(FILE_PREFIX) && name.endsWith(FILE_SUFFIX) && name.length > FILE_PREFIX.length + FILE_SUFFIX.length

    /**
     * 从现有文件名里挑出要删除的（最旧的）。
     *
     * 文件名带 `yyyyMMdd-HHmmss`，字典序即时间序，因此不需要读文件内容或 mtime。
     * [keep] 是「保留几个」，包含刚新建的那个文件；`keep <= 0` 无意义，保守地一个都不删
     * （宁可多留，也不能把用户唯一一份现场日志删光）。
     */
    fun pruneTargets(names: List<String>, keep: Int): List<String> {
        if (keep <= 0) return emptyList()
        val logs = names.filter { isLogFile(it) }.sorted()
        val excess = logs.size - keep
        if (excess <= 0) return emptyList()
        return logs.subList(0, excess)
    }
}
