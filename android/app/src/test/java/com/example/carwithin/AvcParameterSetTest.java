package com.example.carwithin;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

/**
 * 关键帧参数集兜底测试（[Avc#withParameterSets]）。
 *
 * <p>背景：CarLife 2.0 的 IDR 不保证自带 SPS/PPS（小米 CarWith 的百度组件有此现象），
 * 补齐后两个解码器才拿得到参数集。这里只测纯字节行为，解码本身需实机验证。</p>
 */
public class AvcParameterSetTest {
    private static final byte[] SPS={0,0,0,1,0x67,0x42,0x00,0x1e};
    private static final byte[] PPS={0,0,0,1,0x68,(byte)0xce,0x3c,(byte)0x80};
    private static final byte[] IDR={0,0,0,1,0x65,(byte)0x88,(byte)0x84,0x21};
    private static final byte[] SLICE={0,0,0,1,0x41,(byte)0x9a,0x00,0x11};

    @Test public void idrWithoutParameterSetsGetsBothPrepended() {
        byte[] out=Avc.withParameterSets(IDR,SPS,PPS);
        assertEquals(SPS.length+PPS.length+IDR.length,out.length);
        assertArrayEquals(Avc.join(Avc.join(SPS,PPS),IDR),out);
    }
    @Test public void missingPpsIsInsertedRightAfterTheExistingSps() {
        byte[] frame=Avc.join(SPS,IDR); // SPS 自带，缺 PPS
        byte[] out=Avc.withParameterSets(frame,SPS,PPS);
        assertEquals(PPS.length+SPS.length+IDR.length,out.length);
        // H.264 要求 SPS 先于 PPS：结果必须是 [SPS][PPS][IDR]，不能整段前置成 [PPS][SPS][IDR]。
        assertArrayEquals(Avc.join(Avc.join(SPS,PPS),IDR),out);
    }
    @Test public void missingSpsIsPrependedBeforeTheExistingPps() {
        byte[] frame=Avc.join(PPS,IDR); // PPS 自带，缺 SPS
        byte[] out=Avc.withParameterSets(frame,SPS,PPS);
        assertEquals(SPS.length+PPS.length+IDR.length,out.length);
        assertArrayEquals(Avc.join(Avc.join(SPS,PPS),IDR),out);
    }
    @Test public void completeAccessUnitIsReturnedUntouched() {
        byte[] frame=Avc.join(Avc.join(SPS,PPS),IDR);
        assertSame(frame,Avc.withParameterSets(frame,SPS,PPS));
    }
    @Test public void nonIdrFrameIsNeverRewritten() {
        assertSame(SLICE,Avc.withParameterSets(SLICE,SPS,PPS));
    }
    @Test public void missingCacheLeavesTheFrameAlone() {
        assertSame(IDR,Avc.withParameterSets(IDR,null,null));
        byte[] out=Avc.withParameterSets(IDR,SPS,null);
        assertEquals(SPS.length+IDR.length,out.length);
        assertArrayEquals(Avc.join(SPS,IDR),out);
    }
    @Test public void threeByteStartCodesSurviveTheRewrite() {
        byte[] sps={0,0,1,0x67,0x42};
        byte[] idr={0,0,1,0x65,(byte)0x88};
        byte[] out=Avc.withParameterSets(idr,sps,PPS);
        assertArrayEquals(sps,Arrays.copyOfRange(out,0,sps.length));
        assertArrayEquals(PPS,Arrays.copyOfRange(out,sps.length,sps.length+PPS.length));
        assertArrayEquals(idr,Arrays.copyOfRange(out,sps.length+PPS.length,out.length));
    }
    @Test public void cachedParameterSetsAreRecoverableByTheStreamScanner() {
        // 补齐后的帧必须能被 parameterSet 重新取回，否则解码器仍然启不来。
        byte[] out=Avc.withParameterSets(IDR,SPS,PPS);
        assertArrayEquals(SPS,Avc.parameterSet(out,7));
        assertArrayEquals(PPS,Avc.parameterSet(out,8));
        assertTrue(Avc.hasNal(out,5));
    }
}
