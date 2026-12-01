package com.example.carwithin;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

/**
 * 春风 10920 逐帧请求「两段各自计时」读取路径测试
 * （[TailingProtocol#readAuxiliary(InputStream, TailingProtocol.ReadTimeout, int, int)]）。
 *
 * <p>语义：等首字节 idleMillis，首字节到达后换一个<b>新的有限</b>截止时间 remainderMillis
 * 读完帧头与载荷。两段各 5s，所以「首字节慢」不会连累后半段（旧版是一次累积 5s 覆盖整帧）。
 * 中段停流不能用 0（无限等待）：会让会话无声挂死、一条日志都没有，因此只能结束会话。</p>
 */
public class AuxiliaryReadTimeoutTest {
    /** 仪表在 10920 上发的 114 请求：size=0 的配套帧头部。 */
    private static final byte[] REQUEST_114=TailingProtocol.auxiliary(114,0,null);
    private static final int IDLE_MILLIS=5000;
    private static final int REMAINDER_MILLIS=5000;

    /** 记录 setSoTimeout 调用序列；生产代码里对应的是 socket::setSoTimeout。 */
    private static final class Timeouts implements TailingProtocol.ReadTimeout {
        final List<Integer> applied=new ArrayList<>();
        @Override public void apply(int millis) {applied.add(millis);}
        /** 当前生效的是第几次 apply（从 1 开始，0 表示还没设过）——用来锁定「哪一段用了哪个超时」。 */
        int generation(){return applied.size();}
    }

    /**
     * 按 chunk 分片吐字节的流；可配置「第一次读就抛超时」「读到第 N 字节后停流」，
     * 并记录每个下标字节被读走时生效的超时值与该值的 apply 序号。
     */
    private static final class FragmentedStream extends InputStream {
        private final byte[] data;
        private final int chunk;
        private final Timeouts timeouts;
        private boolean timeoutOnNextRead;
        private final int stallAfterBytes;
        private int at;
        final Map<Integer,Integer> timeoutWhenReading=new HashMap<>();
        final Map<Integer,Integer> generationWhenReading=new HashMap<>();

        FragmentedStream(byte[] data,int chunk,Timeouts timeouts,boolean timeoutOnNextRead) {
            this(data,chunk,timeouts,timeoutOnNextRead,-1);
        }

        FragmentedStream(byte[] data,int chunk,Timeouts timeouts,boolean timeoutOnNextRead,int stallAfterBytes) {
            this.data=data;this.chunk=chunk;this.timeouts=timeouts;
            this.timeoutOnNextRead=timeoutOnNextRead;this.stallAfterBytes=stallAfterBytes;
        }

        /** 模拟中段停流：已消费够 stallAfterBytes 字节后，每次读都抛超时。 */
        private void checkStall()throws SocketTimeoutException {
            if(stallAfterBytes>=0 && at>=stallAfterBytes)throw new SocketTimeoutException("模拟中段停流");
        }

        @Override public int read()throws IOException {
            if(timeoutOnNextRead){timeoutOnNextRead=false;throw new SocketTimeoutException("模拟首字节前超时");}
            checkStall();
            if(at>=data.length)return -1;
            record(at);
            return data[at++]&255;
        }

        @Override public int read(byte[] buffer,int offset,int length)throws IOException {
            if(timeoutOnNextRead){timeoutOnNextRead=false;throw new SocketTimeoutException("模拟首字节前超时");}
            checkStall();
            if(at>=data.length)return -1;
            int count=Math.min(Math.min(length,chunk),data.length-at);
            for(int i=0;i<count;i++)record(at+i);
            System.arraycopy(data,at,buffer,offset,count);
            at+=count;
            return count;
        }

        /** 记录「本次要读走的第 index 个字节」在读取时生效的超时值与 apply 序号。 */
        private void record(int index) {
            timeoutWhenReading.put(index,timeouts.applied.isEmpty()?-1:timeouts.applied.get(timeouts.applied.size()-1));
            generationWhenReading.put(index,timeouts.generation());
        }

        /** 还剩多少字节没被消费（用来断言「报错后不再往下读」）。 */
        int remaining(){return data.length-at;}
    }

    @Test public void firstByteAndRemainderUseSeparateDeadlines()throws Exception {
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(REQUEST_114,8,timeouts,false);
        assertEquals(114,TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS).command());
        assertEquals(List.of(IDLE_MILLIS,REMAINDER_MILLIS),timeouts.applied);
        // 第 0 字节在第一段（等首字节）下读，第 1-7 字节在第二段（读满帧头）下读。
        assertEquals(Integer.valueOf(1),in.generationWhenReading.get(0));
        for(int i=1;i<8;i++) assertEquals("第 "+i+" 字节必须在第二段截止时间下读取",
            Integer.valueOf(2),in.generationWhenReading.get(i));
    }

    @Test public void idleAndRemainderAreIndependentParameters()throws Exception {
        // 故意给两个不同的数字：如果实现只用一个参数，这条立刻红（迁就实现的写法会漏掉这点）。
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(REQUEST_114,8,timeouts,false);
        assertEquals(114,TailingProtocol.readAuxiliary(in,timeouts,5000,3000).command());
        assertEquals(List.of(5000,3000),timeouts.applied);
    }

    @Test public void headerSplitAcrossReadsIsAssembled()throws Exception {
        Timeouts timeouts=new Timeouts();
        // 一字节一字节到达：模拟 TCP 把 8 字节头拆成多段。
        FragmentedStream in=new FragmentedStream(REQUEST_114,1,timeouts,false);
        TailingProtocol.Auxiliary request=TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
        assertEquals(114,request.command());
        assertEquals(0,request.payload().length);
    }

    @Test public void payloadSplitAcrossReadsIsAssembled()throws Exception {
        byte[] payload={1,2,3,4,5};
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(TailingProtocol.auxiliary(50,7,payload),2,timeouts,false);
        TailingProtocol.Auxiliary request=TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
        assertEquals(50,request.command());
        assertEquals(7,request.token());
        assertArrayEquals(payload,request.payload());
    }

    @Test public void firstByteTimeoutKeepsTheStreamAligned()throws Exception {
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(REQUEST_114,8,timeouts,true);
        try {
            TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
            fail("首字节前超时必须抛 SocketTimeoutException");
        } catch(SocketTimeoutException expected) {
            // 单字节 read() 超时不消费任何字节，文案要说明「等仪表拉帧」而不是「格式不匹配」。
            assertTrue(String.valueOf(expected.getMessage()).contains("等待仪表拉帧超时"));
        }
        // 首字节前超时连第二段都不会进，所以只设了一次 idle。
        assertEquals(List.of(IDLE_MILLIS),timeouts.applied);
        // 同一路流再读一次必须还是完整的一帧 —— 这就是「要么完整、要么零消费」的证明。
        TailingProtocol.Auxiliary retried=TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
        assertEquals(114,retried.command());
        assertEquals(0,retried.payload().length);
        assertEquals(List.of(IDLE_MILLIS,IDLE_MILLIS,REMAINDER_MILLIS),timeouts.applied);
    }

    @Test public void successfulPullRestoresBothDeadlinesForTheNextFrame()throws Exception {
        // 防「第二段截止时间泄漏到下一拍」：这是把后续帧永久阻塞的唯一护栏。
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(concat(REQUEST_114,REQUEST_114),8,timeouts,false);
        assertEquals(114,TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS).command());
        assertEquals(114,TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS).command());
        assertEquals(List.of(IDLE_MILLIS,REMAINDER_MILLIS,IDLE_MILLIS,REMAINDER_MILLIS),timeouts.applied);
    }

    @Test public void stalledMidFrameReportsStageSpecificTimeout()throws Exception {
        // 首字节已到、后续停流：文案必须与「等待仪表拉帧超时」区分开，并报出还剩多少字节。
        Timeouts timeouts=new Timeouts();
        // chunk=1 + 第 3 字节后停流：首字节 + 帧头 2 字节到达，剩 5 字节等不到。
        FragmentedStream in=new FragmentedStream(REQUEST_114,1,timeouts,false,3);
        try {
            TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
            fail("中段停流必须抛 SocketTimeoutException");
        } catch(SocketTimeoutException expected) {
            String message=String.valueOf(expected.getMessage());
            assertTrue("要区分阶段："+message,message.contains("帧头/载荷未读完"));
            assertTrue("要报剩余字节："+message,message.contains("剩余 5 字节"));
            assertFalse("不能与拉帧超时混成一句："+message,message.contains("等待仪表拉帧超时"));
        }
        // 中段停流仍然是有界等待：两段超时都已设过，不会退回无限等待。
        assertEquals(List.of(IDLE_MILLIS,REMAINDER_MILLIS),timeouts.applied);
    }

    @Test public void firstByteEofIsNotTreatedAsTimeout()throws Exception {
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(new byte[0],8,timeouts,false);
        try {
            TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
            fail("首字节即 EOF 必须抛 EOFException");
        } catch(EOFException expected) {
            assertTrue(String.valueOf(expected.getMessage()).contains("视频通道已关闭"));
        } catch(SocketTimeoutException wrong) {
            fail("EOF 不应被当成超时："+wrong.getMessage());
        }
    }

    @Test public void eofInTheMiddleOfPayloadIsNotTreatedAsTimeout()throws Exception {
        // 仪表掉线（payload 只到一半）必须报「视频通道已关闭」，
        // 不能被当成「等待仪表拉帧超时」，否则实车日志会把掉线误报成拉帧慢。
        byte[] truncated=concat(header(50,5,7),new byte[]{1,2});   // 声明 5 字节，只给 2 字节
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(truncated,8,timeouts,false);
        try {
            TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
            fail("payload 中途 EOF 必须抛 EOFException");
        } catch(EOFException expected) {
            assertTrue(String.valueOf(expected.getMessage()).contains("视频通道已关闭"));
        } catch(SocketTimeoutException wrong) {
            fail("payload 中途 EOF 不应被当成超时："+wrong.getMessage());
        }
    }

    @Test public void oversizedPayloadIsRejectedAfterTheHeader()throws Exception {
        // size>8192 是终态错误：8 字节头已经被消费，异常必须直接抛出、不能继续往下读。
        Timeouts timeouts=new Timeouts();
        FragmentedStream in=new FragmentedStream(header(50,8193,7),1,timeouts,false);
        try {
            TailingProtocol.readAuxiliary(in,timeouts,IDLE_MILLIS,REMAINDER_MILLIS);
            fail("size=8193 必须被拒绝");
        } catch(IOException expected) {
            assertTrue(String.valueOf(expected.getMessage()).contains("配套帧超出支持长度"));
        }
        assertEquals("头读完后应立即报错，不再消费后续字节",0,in.remaining());
    }

    @Test public void nonPositiveTimeoutsAreRejected()throws Exception {
        Timeouts timeouts=new Timeouts();
        for(int bad:new int[]{0,-1,Integer.MIN_VALUE}) {
            try {
                TailingProtocol.readAuxiliary(
                    new ByteArrayInputStream(REQUEST_114),timeouts,IDLE_MILLIS,bad);
                fail("remainderMillis="+bad+" 必须被拒绝");
            } catch(IllegalArgumentException expected) {
                assertTrue(String.valueOf(expected.getMessage()).contains("剩余字节读超时"));
            }
            try {
                TailingProtocol.readAuxiliary(
                    new ByteArrayInputStream(REQUEST_114),timeouts,bad,REMAINDER_MILLIS);
                fail("idleMillis="+bad+" 必须被拒绝");
            } catch(IllegalArgumentException expected) {
                assertTrue(String.valueOf(expected.getMessage()).contains("首字节读超时"));
            }
        }
        // 参数非法时不应该碰流（一次 apply 都没发生）。
        assertTrue(timeouts.applied.isEmpty());
    }

    @Test public void nullTimeoutFallsBackToWholeFrameRead()throws Exception {
        // 不传超时调节器时退回旧行为（整段读），台铃/极核与既有调用点不受影响。
        TailingProtocol.Auxiliary request=
            TailingProtocol.readAuxiliary(new ByteArrayInputStream(REQUEST_114),null,IDLE_MILLIS,REMAINDER_MILLIS);
        assertEquals(114,request.command());
        assertEquals(0,request.payload().length);
    }

    private static byte[] header(int command,int size,int token) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort((short)command).putShort((short)size).putInt(token).array();
    }

    private static byte[] concat(byte[] a,byte[] b) {
        byte[] out=Arrays.copyOf(a,a.length+b.length);
        System.arraycopy(b,0,out,a.length,b.length);
        return out;
    }
}
