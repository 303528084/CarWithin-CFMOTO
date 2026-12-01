package com.example.carwithin.vendor.carlife

import com.example.carwithin.KeyAction
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 425992（HU→MD 按键）的编码与通道选择。
 *
 * 放在 `vendor.carlife` 包里是因为 [CarLifeLink.keyBody] / [CarLifeLink.keyChannel] 是包内可见的
 * 纯函数——把它们公开到 API 上没有必要，单测跟实现同包就能断言。
 *
 * 这些断言的价值在于：字节序列和通道号是「手机端能不能收到」的唯一判据。
 * 现场装一次机要骑车到车边，不能靠「大概是 0x08 吧」去试，
 * 所以把 19 → `08 13` 这种事实钉在单测里，改坏了当场就红。
 */
class CarLifeKeyTest {

    // ------------------------------------------------------------ body 编码

    @Test
    fun upEncodesAsFieldOneVarint() {
        // 19 = 上。field 1 wiretype 0 → tag 0x08，varint 19 = 0x13（单字节，最高位为 0）
        assertArrayEquals(byteArrayOf(0x08, 0x13), CarLifeLink.keyBody(19))
    }

    @Test
    fun downEncodesAsFieldOneVarint() {
        // 20 = 下
        assertArrayEquals(byteArrayOf(0x08, 0x14), CarLifeLink.keyBody(20))
    }

    @Test
    fun enterEncodesAsFieldOneVarint() {
        // 23 = DPAD_CENTER / 确认 → 0x17
        assertArrayEquals(byteArrayOf(0x08, 0x17), CarLifeLink.keyBody(23))
    }

    @Test
    fun backEncodesAsFieldOneVarint() {
        // 4 = BACK / 返回 → 0x04
        assertArrayEquals(byteArrayOf(0x08, 0x04), CarLifeLink.keyBody(4))
    }

    @Test
    fun zeroKeycodeKeepsOneVarintByte() {
        // 0 也必须写出一个 0x00，不能省略：protobuf 的 varint 编码里 0 是合法的一字节值，
        // 少了它手机端读到的就是「没有 field 1」的新消息。
        assertArrayEquals(byteArrayOf(0x08, 0x00), CarLifeLink.keyBody(0))
    }

    @Test
    fun twoByteVarintIsLittleEndianGroupsOfSevenBits() {
        // 219 = KEYCODE_ASSIST（iOS 侧映射表里也有）。219 = 0b1_1011_011
        // → 低位 7 位 0x5B 带续位 = 0xDB，剩余 1 = 0x01
        assertArrayEquals(byteArrayOf(0x08, 0xDB.toByte(), 0x01), CarLifeLink.keyBody(219))
    }

    @Test
    fun threeByteVarintStillCarriesASingleField() {
        // 30000 → 0x30|0x80 = 0xB0、(30000>>>7)=234 → 0x6A|0x80 = 0xEA、(234>>>7)=1 → 0x01
        assertArrayEquals(
            byteArrayOf(0x08, 0xB0.toByte(), 0xEA.toByte(), 0x01),
            CarLifeLink.keyBody(30000),
        )
    }

    @Test
    fun everyBodyStartsWithTheFieldOneTag() {
        // 标签字节恒为 0x08 = (field 1 << 3) | wiretype 0。写错字段号手机端会当成未知字段丢掉。
        for (code in intArrayOf(3, 4, 19, 20, 21, 22, 23, 66, 79, 85, 87, 88, 219, 231)) {
            val body = CarLifeLink.keyBody(code)
            assertTrue("keycode=$code 的 body 不应为空", body.isNotEmpty())
            assertEquals("keycode=$code 的 tag 必须是 0x08", 0x08.toByte(), body[0])
        }
    }

    // ------------------------------------------------------------ 通道选择

    @Test
    fun defaultChannelIsCmdOn7240() {
        assertEquals(CarLifeLink.Channel.CMD, CarLifeLink.keyChannel(false))
        assertEquals(7240, CarLifeLink.keyChannel(false).port)
    }

    @Test
    fun viaTouchSwitchesToTouchOn9340() {
        assertEquals(CarLifeLink.Channel.TOUCH, CarLifeLink.keyChannel(true))
        assertEquals(9340, CarLifeLink.keyChannel(true).port)
    }

    @Test
    fun theTwoChannelsAreActuallyDifferentSockets() {
        // 若两者相同，这个「验证变量」就毫无意义——本轮要试的正是 CMD 与 TOUCH 哪条被手机端接受。
        assertTrue(CarLifeLink.keyChannel(true) !== CarLifeLink.keyChannel(false))
        assertTrue(CarLifeLink.keyChannel(true).port != CarLifeLink.keyChannel(false).port)
    }

    @Test
    fun messageIdIsTheOneFromThePhoneSideHandler() {
        // 手机端 App/CarLifeOutput.swift:715 的 case 425992，改这个数就等于换了个消息。
        assertEquals(425992, CarLifeLink.MSG_HU_KEY)
    }

    // ------------------------------------------------------------ KeyAction 映射

    @Test
    fun keyActionsCoverTheFourPhysicalButtons() {
        assertEquals(
            listOf("上", "下", "确认", "返回"),
            KeyAction.entries.map { it.label },
        )
        assertEquals(listOf(19, 20, 23, 4), KeyAction.entries.map { it.keycode })
    }

    @Test
    fun keyActionKeycodesAreAndroidStandard() {
        assertEquals(19, KeyAction.UP.keycode)     // KEYCODE_DPAD_UP
        assertEquals(20, KeyAction.DOWN.keycode)   // KEYCODE_DPAD_DOWN
        assertEquals(23, KeyAction.ENTER.keycode)  // KEYCODE_DPAD_CENTER
        assertEquals(4, KeyAction.BACK.keycode)    // KEYCODE_BACK
    }

    @Test
    fun keyActionBodiesMatchTheExpectedBytes() {
        // UI 走 KeyAction、协议层拿 keycode，两条路径必须产出同一份字节；
        // 这里把四个按钮的完整字节写死，任何一方改动都会红。
        val expected = mapOf(
            KeyAction.UP to byteArrayOf(0x08, 0x13),
            KeyAction.DOWN to byteArrayOf(0x08, 0x14),
            KeyAction.ENTER to byteArrayOf(0x08, 0x17),
            KeyAction.BACK to byteArrayOf(0x08, 0x04),
        )
        assertEquals(KeyAction.entries.toSet(), expected.keys)
        expected.forEach { (action, bytes) ->
            assertArrayEquals("${action.label} 的 body 不对", bytes, CarLifeLink.keyBody(action.keycode))
        }
    }

    @Test
    fun noTwoActionsShareAKeycodeOrALabel() {
        assertEquals(KeyAction.entries.size, KeyAction.entries.map { it.keycode }.toSet().size)
        assertEquals(KeyAction.entries.size, KeyAction.entries.map { it.label }.toSet().size)
        assertFalse(KeyAction.entries.map { it.label }.any { it.isBlank() })
    }
}
