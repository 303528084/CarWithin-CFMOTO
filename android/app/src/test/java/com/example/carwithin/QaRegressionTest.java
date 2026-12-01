package com.example.carwithin;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * QA 独立回归用例（Round 1-3）。
 *
 * <p>与工程师的用例刻意错开断言方式：这里一律对「需求或参考实现的语义」断言，不复用他的
 * 断言写法，用于交叉验证。包含三组：</p>
 * <ul>
 *   <li>春风协议字节层（SN 回包、起始码归一化、参数集补齐顺序、Transport 枚举顺序）</li>
 *   <li>春风 10920 逐帧请求「两段各自计时」的零字节消费保证</li>
 *   <li>回归护栏：台铃/极核依赖的旧两参 {@code readAuxiliary} 行为</li>
 * </ul>
 */
public class QaRegressionTest {
    private static final byte[] SPS = {0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1e};
    private static final byte[] PPS = {0, 0, 0, 1, 0x68, (byte) 0xce, 0x3c, (byte) 0x80};
    private static final byte[] IDR = {0, 0, 0, 1, 0x65, (byte) 0x88, (byte) 0x84, 0x21};
    private static final byte[] SLICE = {0, 0, 0, 1, 0x41, (byte) 0x9a, 0x00, 0x11};

    // ======================================================= A. SN 回包 =====

    /**
     * 记录一个事实而不是假设：单测 classpath 上 org.json 是 android.jar 的桩，
     * 调用会抛 "Method ... not mocked"，所以无法用 new JSONObject(...) 做解析断言。
     * 若哪天这里变成 true，说明 classpath 有真 org.json，应改用它。
     */
    @Test public void orgJsonIsAStubOnTheUnitTestClasspath() {
        boolean usable;
        try {
            usable = new org.json.JSONObject("{\"a\":1}").getInt("a") == 1;
        } catch (Throwable t) {
            usable = false;
        }
        assertFalse("org.json 在单测里可用，应改用 JSONObject 解析断言", usable);
    }

    /** 八类边界输入，id 必须原样出现在引号内（逐字相等，不用 contains）。 */
    @Test public void serialIdIsQuotedForEveryBoundaryInput() {
        String[][] cases = {
                {"12345", "12345"},
                {"000012345", "000012345"},
                {"-0012", "-0012"},
                {"0", "0"},
                {"", ""},
                {"1234567890123456789", "1234567890123456789"},   // 19 位，超过旧的 18 位直通上界
                {"序列号ABC", "序列号ABC"},                        // 中文
                {"a b\tc\nd", "a b\\tc\\nd"},                      // 制表/换行必须转义
        };
        for (String[] c : cases) {
            String body = TailingProtocol.serialResult(c[0]);
            String expected = "{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"" + c[1]
                    + "\",\"client_set\":\"easy_conn\"}";
            assertEquals("SN=\"" + c[0] + "\" 回包不符", expected, body);
        }
    }

    @Test public void serialResultHandlesNullWithoutThrowing() {
        String body = TailingProtocol.serialResult(null);
        assertEquals("{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"\",\"client_set\":\"easy_conn\"}", body);
    }

    @Test public void serialQuoteAndBackslashAreEscaped() {
        String body = TailingProtocol.serialResult("a\"b\\c");
        assertEquals("{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"a\\\"b\\\\c\",\"client_set\":\"easy_conn\"}",
                body);
    }

    /** 回包里绝不能出现裸的前导零数字（JSON 数字文法非法），只能出现在引号内。 */
    @Test public void noBareLeadingZeroNumberSurvives() {
        String[] serials = {"000012345", "-0012", "00", "0"};
        for (String sn : serials) {
            String body = TailingProtocol.serialResult(sn);
            int idAt = body.indexOf("\"id\":") + 5;
            assertTrue(body, body.charAt(idAt) == '"');
            // 去掉 id 字面量后再看全文：任何 ":0 后面跟数字" 的裸字面量都是 bug
            String rest = body.substring(0, idAt) + body.substring(body.indexOf(',', idAt));
            assertFalse("出现裸前导零数字：" + body, rest.matches(".*:\\s*0[0-9].*"));
        }
    }

    // ================================================ E1. 起始码归一化 =====

    @Test public void fourByteStartCodeIsUntouchedByteForByte() throws Exception {
        byte[] au = {0, 0, 0, 1, 0x65, 0x11, 0x22, 0, 0, 0, 1, 0x41, 0x33};
        byte[] pkt = TailingProtocol.h264Frame(au);
        assertEquals("4 字节输入总长不变", 4 + au.length, pkt.length);
        assertArrayEquals("访问单元必须逐字节相同", au, Arrays.copyOfRange(pkt, 4, pkt.length));
        assertEquals(le32(pkt), au.length);
    }

    @Test public void threeByteStartCodeIsNormalisedAndLengthFollowsTheNormalisedSize() throws Exception {
        byte[] au = {0, 0, 1, 0x65, 0x11, 0x22};
        byte[] pkt = TailingProtocol.h264Frame(au);
        assertEquals(4 + au.length + 1, pkt.length);
        assertEquals("长度前缀必须是归一化之后的长度", au.length + 1, le32(pkt));
        assertArrayEquals(new byte[]{0, 0, 0, 1}, Arrays.copyOfRange(pkt, 4, 8));
        assertArrayEquals("NAL 头不能错位：[4..] 必须等于原帧 [3..]", Arrays.copyOfRange(au, 3, au.length),
                Arrays.copyOfRange(pkt, 8, pkt.length));
    }

    @Test public void innerThreeByteStartCodesAreLeftAloneNotCorrupted() throws Exception {
        // 首帧头 4 字节码 + 后续 NAL 用 3 字节码：只归一化首个，其余原样（与 iOS 行为一致）
        byte[] au = {0, 0, 0, 1, 0x65, 0x11, 0, 0, 1, 0x41, 0x33};
        byte[] pkt = TailingProtocol.h264Frame(au);
        assertEquals(4 + au.length, pkt.length);
        assertArrayEquals(au, Arrays.copyOfRange(pkt, 4, pkt.length));

        // 首个 3 字节码：整段平移 +1，内部 3 字节码不得被改写或删字节
        byte[] au2 = {0, 0, 1, 0x65, 0x11, 0, 0, 1, 0x41, 0x33};
        byte[] pkt2 = TailingProtocol.h264Frame(au2);
        assertEquals(4 + au2.length + 1, pkt2.length);
        assertArrayEquals(Arrays.copyOfRange(au2, 3, au2.length), Arrays.copyOfRange(pkt2, 8, pkt2.length));
        // 内部那个 3 字节起始码在输出里仍然存在（未被误删/误改）
        assertTrue(indexOf(Arrays.copyOfRange(pkt2, 8, pkt2.length), new byte[]{0, 0, 1, 0x41}) >= 0);
    }

    @Test public void normalisedFrameStillScansAsIdrWithParameters() throws Exception {
        byte[] au = {0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x68, (byte) 0xce, 0, 0, 1, 0x65, (byte) 0x88};
        byte[] pkt = TailingProtocol.h264Frame(au);
        byte[] out = Arrays.copyOfRange(pkt, 4, pkt.length);
        assertTrue("归一化后必须还能扫到 IDR(5)", Avc.hasNal(out, 5));
        assertTrue("归一化后必须还能扫到 SPS(7)", Avc.hasNal(out, 7));
        assertTrue("归一化后必须还能扫到 PPS(8)", Avc.hasNal(out, 8));
    }

    // ============================================== E2. 参数集补齐顺序 =====

    @Test public void missingPpsIsInsertedRightAfterTheSpsWithNoByteLoss() {
        byte[] frame = Avc.join(SPS, IDR);
        byte[] out = Avc.withParameterSets(frame, SPS, PPS);
        assertEquals(frame.length + PPS.length, out.length);
        // 1) 插入点是 SPS 结束处（SPS 长度处），PPS 之后紧跟原帧剩余部分
        assertArrayEquals(SPS, Arrays.copyOfRange(out, 0, SPS.length));
        assertArrayEquals(PPS, Arrays.copyOfRange(out, SPS.length, SPS.length + PPS.length));
        assertArrayEquals(IDR, Arrays.copyOfRange(out, SPS.length + PPS.length, out.length));
        // 2) 把插入的 PPS 抽掉后必须逐字节等于原帧：不得改写、不得丢段、不得重排
        byte[] withoutInserted = new byte[out.length - PPS.length];
        System.arraycopy(out, 0, withoutInserted, 0, SPS.length);
        System.arraycopy(out, SPS.length + PPS.length, withoutInserted, SPS.length, out.length - SPS.length - PPS.length);
        assertArrayEquals("抽掉插入的 PPS 后必须还原成原帧", frame, withoutInserted);
        // 3) 绝不能是 [PPS][SPS][...]
        assertFalse("[PPS] 被前置了", indexOf(out, Avc.join(PPS, SPS)) == 0);
    }

    @Test public void missingSpsIsPrependedAndNothingIsLost() {
        byte[] frame = Avc.join(PPS, IDR);
        byte[] out = Avc.withParameterSets(frame, SPS, PPS);
        assertEquals(frame.length + SPS.length, out.length);
        assertTrue("原帧字节必须在输出中连续出现", indexOf(out, frame) >= 0);
        assertArrayEquals(SPS, Arrays.copyOfRange(out, 0, SPS.length));
        assertArrayEquals(frame, Arrays.copyOfRange(out, SPS.length, out.length));
    }

    @Test public void bothMissingPrependsSpsThenPps() {
        byte[] out = Avc.withParameterSets(IDR, SPS, PPS);
        assertArrayEquals(Avc.join(Avc.join(SPS, PPS), IDR), out);
        assertTrue(indexOf(out, SPS) < indexOf(out, PPS));
    }

    @Test public void completeFrameReturnsTheSameInstance() {
        byte[] complete = Avc.join(Avc.join(SPS, PPS), IDR);
        assertSame(complete, Avc.withParameterSets(complete, SPS, PPS));
    }

    @Test public void nonIdrReturnsTheSameInstance() {
        assertSame(SLICE, Avc.withParameterSets(SLICE, SPS, PPS));
        // 含 SPS 但没有 IDR 的帧同样不该动
        byte[] spsOnly = Avc.join(SPS, SLICE);
        assertSame(spsOnly, Avc.withParameterSets(spsOnly, SPS, PPS));
    }

    @Test public void insertedSetsAreRecoverableByRescanning() {
        byte[] ppsFixed = Avc.withParameterSets(Avc.join(SPS, IDR), SPS, PPS);
        assertArrayEquals(SPS, Avc.parameterSet(ppsFixed, 7));
        assertArrayEquals(PPS, Avc.parameterSet(ppsFixed, 8));

        byte[] spsFixed = Avc.withParameterSets(Avc.join(PPS, IDR), SPS, PPS);
        assertArrayEquals(SPS, Avc.parameterSet(spsFixed, 7));
        assertArrayEquals(PPS, Avc.parameterSet(spsFixed, 8));
    }

    @Test public void threeByteStartCodeFramesKeepOrderToo() {
        byte[] sps3 = {0, 0, 1, 0x67, 0x42};
        byte[] pps3 = {0, 0, 1, 0x68, (byte) 0xce};
        byte[] idr3 = {0, 0, 1, 0x65, (byte) 0x88};
        byte[] out = Avc.withParameterSets(Avc.join(sps3, idr3), sps3, pps3);
        assertArrayEquals(Avc.join(Avc.join(sps3, pps3), idr3), out);
    }

    @Test public void nullAndEmptyInputsAreSafe() {
        assertNull(Avc.withParameterSets(null, SPS, PPS));
        byte[] empty = new byte[0];
        assertSame(empty, Avc.withParameterSets(empty, SPS, PPS));
        assertSame(IDR, Avc.withParameterSets(IDR, null, null));
        // 只缓存 PPS（sps 为 null）不能 NPE，且 PPS 必须在 IDR 之前
        byte[] out = Avc.withParameterSets(IDR, null, PPS);
        assertArrayEquals(PPS, Arrays.copyOfRange(out, 0, PPS.length));
    }

    // ================================ G. 春风逐帧请求的分段截止时间 =====

    private static final byte[] REQUEST_114 = TailingProtocol.auxiliary(114, 0, null);
    private static final int IDLE = 5000;
    private static final int REMAINDER = 5000;

    /** 记录 apply(...) 调用序列，等价于生产代码里的 socket::setSoTimeout。 */
    private static final class Recorder implements TailingProtocol.ReadTimeout {
        final List<Integer> applied = new ArrayList<>();

        @Override public void apply(int millis) {
            applied.add(millis);
        }

        int current() {
            return applied.isEmpty() ? -1 : applied.get(applied.size() - 1);
        }
    }

    /** 按 chunk 分片吐字节的流，并记录每个下标字节被读走时生效的读超时值。 */
    private static final class Chunks extends InputStream {
        private final byte[] data;
        private final int chunk;
        private final Recorder recorder;
        private boolean failNextRead;
        private int at;
        final Map<Integer, Integer> timeoutWhenReading = new HashMap<>();

        Chunks(byte[] data, int chunk, Recorder recorder) {
            this.data = data;
            this.chunk = chunk;
            this.recorder = recorder;
        }

        Chunks failNextRead() {
            failNextRead = true;
            return this;
        }

        int consumed() {
            return at;
        }

        @Override public int read() throws IOException {
            if (failNextRead) {
                failNextRead = false;
                throw new SocketTimeoutException("模拟首字节前超时");
            }
            if (at >= data.length) return -1;
            timeoutWhenReading.put(at, recorder.current());
            return data[at++] & 255;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            if (failNextRead) {
                failNextRead = false;
                throw new SocketTimeoutException("模拟首字节前超时");
            }
            if (at >= data.length) return -1;
            int count = Math.min(Math.min(length, chunk), data.length - at);
            for (int i = 0; i < count; i++) {
                timeoutWhenReading.put(at + i, recorder.current());
                buffer[offset + i] = data[at + i];
            }
            at += count;
            return count;
        }
    }

    /** 首字节在 idle 下读，第 1-7 字节必须在「重新计时的 remainder」下读（不能是 0 无限等待）。 */
    @Test public void idleDeadlineCoversTheFirstByteAndRemainderCoversTheRest() throws Exception {
        Recorder recorder = new Recorder();
        Chunks in = new Chunks(REQUEST_114, 3, recorder);
        TailingProtocol.Auxiliary request =
                TailingProtocol.readAuxiliary(in, recorder, IDLE, REMAINDER);
        assertEquals(114, request.command());
        assertEquals(0, request.payload().length);
        assertEquals("必须恰好是「设 idle → 设 remainder」两步", List.of(IDLE, REMAINDER), recorder.applied);
        // 防「假绿」：若记录的 key 在循环里没递增，8 个字节会折叠成 1 格，下面的逐字节断言就成了摆设
        assertEquals("8 个字节必须各自独立记录", 8, in.timeoutWhenReading.size());
        assertEquals(Integer.valueOf(IDLE), in.timeoutWhenReading.get(0));
        for (int i = 1; i < 8; i++) {
            assertEquals("第 " + i + " 字节必须在重新计时的 remainder 下读取", Integer.valueOf(REMAINDER),
                    in.timeoutWhenReading.get(i));
        }
        assertFalse("首字节后绝不能再出现 0（无限等待）", recorder.applied.contains(0));
    }

    /**
     * 两段传不同值，逐字节证明「第 0 字节绑第一次 apply、第 1-7 字节绑第二次 apply」，
     * 而不是靠两个相等的 5000 蒙过去。chunk=1 让每一字节单独到达，绑定关系无处可躲。
     */
    @Test public void distinctStageDeadlinesProveThePerByteBinding() throws Exception {
        Recorder recorder = new Recorder();
        Chunks in = new Chunks(REQUEST_114, 1, recorder);
        TailingProtocol.Auxiliary request = TailingProtocol.readAuxiliary(in, recorder, 5000, 3000);
        assertEquals(114, request.command());
        assertEquals(List.of(5000, 3000), recorder.applied);
        assertEquals("8 个字节必须各自独立记录", 8, in.timeoutWhenReading.size());
        assertEquals("第 0 字节必须在第一次 apply(5000) 之后读", Integer.valueOf(5000),
                in.timeoutWhenReading.get(0));
        for (int i = 1; i < 8; i++) {
            assertEquals("第 " + i + " 字节必须在第二次 apply(3000) 之后读", Integer.valueOf(3000),
                    in.timeoutWhenReading.get(i));
        }
    }

    /**
     * 独立复现「成功后下一拍必须重新设回 idle」：这是防止 remainder 泄漏到下一拍的唯一护栏。
     * 序列应为 idle,remainder,idle,remainder；若第二拍开头不是 idle，说明首字节将按错误的超时等。
     */
    @Test public void successfulPullResetsTheIdleDeadlineForTheNextPull() throws Exception {
        Recorder recorder = new Recorder();
        byte[] twoFrames = new byte[REQUEST_114.length * 2];
        System.arraycopy(REQUEST_114, 0, twoFrames, 0, REQUEST_114.length);
        System.arraycopy(REQUEST_114, 0, twoFrames, REQUEST_114.length, REQUEST_114.length);
        Chunks in = new Chunks(twoFrames, 8, recorder);
        assertEquals(114, TailingProtocol.readAuxiliary(in, recorder, IDLE, REMAINDER).command());
        assertEquals(114, TailingProtocol.readAuxiliary(in, recorder, IDLE, REMAINDER).command());
        assertEquals("第二拍必须重新设回 idle", List.of(IDLE, REMAINDER, IDLE, REMAINDER), recorder.applied);
    }

    /**
     * 零字节消费：首字节前超时后，同一路流再读一次必须还能解析出完整 114 帧。
     * 这条若红，「半包超时丢字节」的修复就是假的。
     */
    @Test public void firstByteTimeoutConsumesNothingSoTheNextPullStillParses() throws Exception {
        Recorder recorder = new Recorder();
        Chunks in = new Chunks(REQUEST_114, 8, recorder).failNextRead();
        try {
            TailingProtocol.readAuxiliary(in, recorder, IDLE, REMAINDER);
            fail("首字节前超时必须抛 SocketTimeoutException");
        } catch (SocketTimeoutException expected) {
            assertTrue("文案必须说明是在等仪表拉帧：" + expected.getMessage(),
                    String.valueOf(expected.getMessage()).contains("等待仪表拉帧超时"));
        }
        assertEquals("超时不得消费任何字节", 0, in.consumed());
        assertEquals("首字节前超时只该有第一次 apply(idle)", List.of(IDLE), recorder.applied);
        TailingProtocol.Auxiliary second =
                TailingProtocol.readAuxiliary(in, recorder, IDLE, REMAINDER);
        assertEquals("超时若消费了字节，这里会读到错位命令", 114, second.command());
        assertEquals(0, second.payload().length);
        assertEquals("首字节前超时不会也不该设 remainder", List.of(IDLE, IDLE, REMAINDER), recorder.applied);
    }

    /**
     * 首字节已到、载荷中途 EOF：必须报「视频通道已关闭」，不能伪装成超时
     * （否则实车日志会把仪表掉线误报成拉帧慢）。
     */
    @Test public void payloadEofMidFrameIsReportedAsEofNotTimeout() throws Exception {
        byte[] full = TailingProtocol.auxiliary(50, 7, new byte[]{1, 2, 3, 4, 5});
        byte[] truncated = Arrays.copyOf(full, full.length - 3);   // 头完整，载荷只到 2 字节
        try {
            TailingProtocol.readAuxiliary(new ByteArrayInputStream(truncated), new Recorder(), IDLE, REMAINDER);
            fail("载荷中途 EOF 必须抛 EOFException");
        } catch (EOFException expected) {
            assertTrue("文案应指向通道关闭：" + expected.getMessage(),
                    String.valueOf(expected.getMessage()).contains("视频通道已关闭"));
        } catch (SocketTimeoutException wrong) {
            fail("EOF 不能被报成超时：" + wrong.getMessage());
        }
    }

    /** 中段停流（首字节已到但帧头/载荷没读完）必须结束会话，且文案要与「等拉帧」区分开。 */
    @Test public void midFrameStallIsReportedAsTruncatedFrameNotAsWaitingForPull() throws Exception {
        byte[] full = TailingProtocol.auxiliary(50, 7, new byte[]{1, 2, 3, 4, 5});
        byte[] truncated = Arrays.copyOf(full, full.length - 3);
        InputStream stalling = new InputStream() {
            private int at;

            @Override public int read() throws IOException {
                if (at >= truncated.length) throw new SocketTimeoutException("模拟中段停流");
                return truncated[at++] & 255;
            }

            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (at >= truncated.length) throw new SocketTimeoutException("模拟中段停流");
                int n = Math.min(len, truncated.length - at);
                System.arraycopy(truncated, at, b, off, n);
                at += n;
                return n;
            }
        };
        try {
            TailingProtocol.readAuxiliary(stalling, new Recorder(), IDLE, REMAINDER);
            fail("中段停流必须抛 SocketTimeoutException");
        } catch (SocketTimeoutException expected) {
            String message = String.valueOf(expected.getMessage());
            assertFalse("不能把中段停流报成「等待仪表拉帧超时」：" + message,
                    message.contains("等待仪表拉帧超时"));
            assertTrue("文案应指明帧头/载荷没读完：" + message, message.contains("未读完"));
        }
    }

    /**
     * 真实 loopback socket 上的中段停流：首字节到了、剩余字节永不到来。
     * 必须在中段截止时间内抛错退出，**不允许挂死** —— 这是本轮「4 参」改动的核心。
     * 带 {@code timeout=8000}：万一实现退化成无限等待，用例会失败而不是把整套挂住。
     */
    @Test(timeout = 8000) public void realSocketMidFrameStallEndsWithinTheDeadline() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        Socket phone = null;
        Socket dash = null;
        try {
            phone = new Socket("127.0.0.1", server.getLocalPort());
            dash = server.accept();
            // 只发 3 字节：首字节被第一段读走，readFully 还要 7 字节，永远等不到
            dash.getOutputStream().write(Arrays.copyOf(REQUEST_114, 3));
            dash.getOutputStream().flush();
            long start = System.nanoTime();
            try {
                TailingProtocol.readAuxiliary(phone.getInputStream(), phone::setSoTimeout, 2000, 400);
                fail("中段停流必须抛 SocketTimeoutException，不能挂死");
            } catch (SocketTimeoutException expected) {
                long waited = (System.nanoTime() - start) / 1000000L;
                assertTrue("必须在中段截止时间附近退出，实际 " + waited + "ms", waited >= 300 && waited <= 3000);
                String message = String.valueOf(expected.getMessage());
                assertTrue("文案必须指明帧头/载荷没读完：" + message, message.contains("未读完"));
                assertTrue("文案必须报出还差几字节：" + message, message.contains("剩余 5 字节"));
                assertFalse("不能把中段停流报成等拉帧：" + message,
                        message.contains("等待仪表拉帧超时"));
            }
        } finally {
            if (dash != null) dash.close();
            if (phone != null) phone.close();
            server.close();
        }
    }

    /** 0/负数超时必须在 API 层被拒：0 等于无限等待，会让中段停流变成无声挂死。 */
    @Test public void nonPositiveDeadlinesAreRejectedSoTheInfiniteWaitCannotReturn() {
        for (int bad : new int[]{0, -1}) {
            try {
                TailingProtocol.readAuxiliary(new ByteArrayInputStream(REQUEST_114),
                        new Recorder(), bad, REMAINDER);
                fail("idleMillis=" + bad + " 必须被拒");
            } catch (IllegalArgumentException expected) {
                // 期望
            } catch (IOException unexpected) {
                fail("应以 IllegalArgumentException 拒绝，实际 " + unexpected);
            }
            try {
                TailingProtocol.readAuxiliary(new ByteArrayInputStream(REQUEST_114),
                        new Recorder(), IDLE, bad);
                fail("remainderMillis=" + bad + " 必须被拒");
            } catch (IllegalArgumentException expected) {
                // 期望
            } catch (IOException unexpected) {
                fail("应以 IllegalArgumentException 拒绝，实际 " + unexpected);
            }
        }
    }

    /** timeout == null 时必须逐字节等价于旧的两参行为（台铃/极核依赖它）。 */
    @Test public void nullTimeoutEqualsTheTwoArgVersionByteForByte() throws Exception {
        byte[] payload = {9, 8, 7};
        byte[] wire = TailingProtocol.auxiliary(50, 1234, payload);

        ByteArrayInputStream oldStream = new ByteArrayInputStream(wire);
        TailingProtocol.Auxiliary oldWay = TailingProtocol.readAuxiliary(oldStream);

        Recorder recorder = new Recorder();
        ByteArrayInputStream newStream = new ByteArrayInputStream(wire);
        TailingProtocol.Auxiliary fallback =
                TailingProtocol.readAuxiliary(newStream, null, IDLE, REMAINDER);

        assertEquals("命令必须一致", oldWay.command(), fallback.command());
        assertEquals("token 必须一致", oldWay.token(), fallback.token());
        assertArrayEquals("载荷必须逐字节一致", oldWay.payload(), fallback.payload());
        assertEquals("两参版本必须读干整流", 0, oldStream.available());
        assertEquals("回退路径必须读干整流（同样整段阻塞，不提前放弃）", 0, newStream.available());
        assertTrue("回退路径不得调用超时调节器", recorder.applied.isEmpty());

        // 回退路径也不能改写异常：原始超时异常必须原样上抛（旧行为）
        InputStream failing = new InputStream() {
            @Override public int read() throws IOException {
                throw new SocketTimeoutException("原始超时");
            }
        };
        try {
            TailingProtocol.readAuxiliary(failing, null, IDLE, REMAINDER);
            fail("回退路径必须让超时异常原样上抛");
        } catch (SocketTimeoutException raw) {
            assertEquals("回退路径不得改写异常文案", "原始超时", raw.getMessage());
        }
    }

    /**
     * 用真实 loopback socket 验证「首字节截止时间真的生效」且「零字节消费」——
     * 不依赖任何 mock：超时必须实际等够时间，成功读取后 SO_TIMEOUT 必须是 remainder（不是 0）。
     */
    @Test(timeout = 8000) public void realSocketProvesZeroConsumptionAndStageDeadlines() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        Socket phone = null;
        Socket dash = null;
        try {
            phone = new Socket("127.0.0.1", server.getLocalPort());
            dash = server.accept();
            long start = System.nanoTime();
            try {
                TailingProtocol.readAuxiliary(phone.getInputStream(), phone::setSoTimeout, 300, 2000);
                fail("仪表一个字都没发时必须抛 SocketTimeoutException");
            } catch (SocketTimeoutException expected) {
                long waited = (System.nanoTime() - start) / 1000000L;
                assertTrue("只等了 " + waited + "ms，说明首字节截止时间没真正设上", waited >= 250);
                assertTrue("文案必须是等拉帧：" + expected.getMessage(),
                        String.valueOf(expected.getMessage()).contains("等待仪表拉帧超时"));
            }
            // 若上一步偷吃了字节，这一步必然解析出错位命令或直接失败
            dash.getOutputStream().write(REQUEST_114);
            dash.getOutputStream().flush();
            TailingProtocol.Auxiliary request =
                    TailingProtocol.readAuxiliary(phone.getInputStream(), phone::setSoTimeout, 2000, 700);
            assertEquals("超时零消费 + 完整解析", 114, request.command());
            assertEquals(0, request.payload().length);
            assertEquals("首字节后必须真实切到 remainder，而不是 0（无限等待）", 700, phone.getSoTimeout());
        } finally {
            if (dash != null) dash.close();
            if (phone != null) phone.close();
            server.close();
        }
    }

    /** 新路径仍必须守住 8192 的上限，不能因为换了读法就放过超长帧。 */
    @Test public void oversizedAuxiliaryFrameIsStillRejectedOnTheNewPath() {
        byte[] wire = TailingProtocol.auxiliary(114, 0, null);
        wire[2] = (byte) 0x28;   // size = 9000，LE
        wire[3] = (byte) 0x23;
        try {
            TailingProtocol.readAuxiliary(new ByteArrayInputStream(wire), new Recorder(), IDLE, REMAINDER);
            fail("超长帧必须被拒");
        } catch (IOException expected) {
            assertTrue("文案应指明超长：" + expected.getMessage(),
                    String.valueOf(expected.getMessage()).contains("超出支持长度"));
        }
    }

    // ===================================================== F. 枚举顺序 =====

    @Test public void transportEnumOnlyAppended() {
        StreamProfile.Transport[] v = StreamProfile.Transport.values();
        assertArrayEquals(new StreamProfile.Transport[]{
                StreamProfile.Transport.DIRECT,
                StreamProfile.Transport.KCP,
                StreamProfile.Transport.TAILING_TCP,
                StreamProfile.Transport.ZEEHO_TCP,
                StreamProfile.Transport.CFMOTO_PXC}, v);
        assertEquals(4, StreamProfile.Transport.CFMOTO_PXC.ordinal());
        // 旧配置（8 字段，无 transport）必须仍解析为 DIRECT
        assertEquals(StreamProfile.Transport.DIRECT, StreamProfile.decode("848,480,20,2000000,0,0,0,80").transport());
        assertEquals(StreamProfile.Transport.ZEEHO_TCP, StreamProfile.decode("1024,480,25,2500000,0,0,0,80,3").transport());
    }

    // ========================================================== helpers =====

    private static int le32(byte[] b) {
        return (b[0] & 255) | (b[1] & 255) << 8 | (b[2] & 255) << 16 | (b[3] & 255) << 24;
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        if (needle.length == 0) return 0;
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) if (haystack[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }
}
