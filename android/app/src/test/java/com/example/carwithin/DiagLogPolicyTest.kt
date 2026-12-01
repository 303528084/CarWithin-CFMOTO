package com.example.carwithin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 诊断日志的落盘规则测试（纯 JVM，无 Android 依赖）。
 *
 * 背景：现场没有电脑，用户只能靠事后 `adb pull` 回来的日志复盘。行格式和文件保留策略是
 * 「事后能不能看懂」的唯一保证，因此把它们从 `DiagLog` 里拆出来单独钉死。
 */
class DiagLogPolicyTest {
    @Test
    fun lineFormatIsTimeThreadTagThenMessage() {
        val line = DiagLogPolicy.format("01-02 03:04:05.678", "Thread-7", "VIDEO", "字节=0 已推流=0")
        assertEquals("01-02 03:04:05.678 [Thread-7] VIDEO | 字节=0 已推流=0", line)
    }

    @Test
    fun multilineMessageIsFlattenedSoOneLogLineIsOnePhysicalLine() {
        val line = DiagLogPolicy.format("01-02 03:04:05.678", "main", "CARWITH", "第一行\n第二行\r\n第三行")
        assertFalse(line.contains('\n'))
        assertFalse(line.contains('\r'))
        assertEquals("01-02 03:04:05.678 [main] CARWITH | 第一行 第二行  第三行", line)
    }

    @Test
    fun onlyOwnLogFilesAreRecognised() {
        assertTrue(DiagLogPolicy.isLogFile("diag-20261201-101010.log"))
        assertFalse(DiagLogPolicy.isLogFile("diag-.log"))
        assertFalse(DiagLogPolicy.isLogFile("carlife-20261201-101010.log"))
        assertFalse(DiagLogPolicy.isLogFile("diag-20261201-101010.txt"))
        assertFalse(DiagLogPolicy.isLogFile("diag-20261201-101010.log.bak"))
    }

    @Test
    fun pruneKeepsNewestFiveFilesAndDropsTheRest() {
        val names = listOf(
            "diag-20261201-101010.log",
            "diag-20261201-090000.log",
            "diag-20261202-080000.log",
            "diag-20261201-230000.log",
            "diag-20261203-000000.log",
            "diag-20261202-120000.log",
            "readme.txt",
        )
        // 6 个日志文件（另有 1 个非日志文件不参与），保留 5 个 → 只删最旧的那一个。
        assertEquals(
            listOf("diag-20261201-090000.log"),
            DiagLogPolicy.pruneTargets(names, 5),
        )
    }

    @Test
    fun pruneDoesNothingWhenFilesFitWithinTheLimit() {
        val names = listOf("diag-20261201-090000.log", "diag-20261201-101010.log")
        assertTrue(DiagLogPolicy.pruneTargets(names, 5).isEmpty())
        assertTrue(DiagLogPolicy.pruneTargets(emptyList(), 5).isEmpty())
    }

    @Test
    fun pruneNeverDeletesWhenKeepIsZeroOrNegative() {
        // keep=0 在业务里不该出现（会把当前文件也删掉），这里锁定「不删」这一保守行为。
        val names = listOf("diag-20261201-090000.log")
        assertTrue(DiagLogPolicy.pruneTargets(names, 0).isEmpty())
        assertTrue(DiagLogPolicy.pruneTargets(names, -1).isEmpty())
    }

    @Test
    fun timestampedNamesSortChronologically() {
        // 保留策略完全依赖「文件名排序 == 时间排序」，这里显式校验格式与排序一致。
        val older = "diag-" + "20261201" + "-235959" + ".log"
        val newer = "diag-" + "20261202" + "-000001" + ".log"
        assertTrue(older < newer)
        assertEquals(listOf(older), DiagLogPolicy.pruneTargets(listOf(newer, older), 1))
    }
}
