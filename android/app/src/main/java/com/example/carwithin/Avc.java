package com.example.carwithin;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

public final class Avc {
    private Avc() {}
    /** Android encoder output may be Annex-B or 4-byte length-prefixed AVC. Refuse unknown framing. */
    public static byte[] annexB(byte[] bytes) {
        if(bytes.length==0)return bytes;
        if(startLength(bytes,0)>0)return bytes.clone();
        ByteArrayOutputStream out=new ByteArrayOutputStream();int at=0;
        while(at<bytes.length) {
            if(bytes.length-at<4)throw new IllegalArgumentException("H.264 长度前缀不完整");
            long size=((bytes[at]&255L)<<24)|((bytes[at+1]&255L)<<16)|((bytes[at+2]&255L)<<8)|(bytes[at+3]&255L);
            at+=4;
            if(size<=0 || size>bytes.length-at)throw new IllegalArgumentException("未知 H.264 封装");
            out.write(new byte[]{0,0,0,1},0,4);out.write(bytes,at,(int)size);at+=(int)size;
        }
        return out.toByteArray();
    }
    public static byte[] bytes(ByteBuffer b) {ByteBuffer c=b.duplicate();byte[] out=new byte[c.remaining()];c.get(out);return out;}
    public static boolean hasNal(byte[] b,int type) {
        for(int i=0;i<b.length-3;i++) {
            int n=startLength(b,i);
            if(n>0 && i+n<b.length && (b[i+n]&31)==type)return true;
        }
        return false;
    }
    public static byte[] join(byte[] a,byte[] b) {
        byte[] c=new byte[a.length+b.length];System.arraycopy(a,0,c,0,a.length);System.arraycopy(b,0,c,a.length,b.length);return c;
    }
    /**
     * 关键帧参数集兜底：CarLife 2.0（含小米 CarWith 的百度组件）不保证每个 IDR 都自带 SPS/PPS，
     * 可能只在会话开头给一次，也可能因为本机是中途加入而整段都没给。
     *
     * <p>把缓存里的 SPS/PPS 补进访问单元，只处理含 IDR（NAL 5）的帧，且只补缺失的那一个，
     * 因此带齐参数集的帧原样返回（不改变既有行为、不放大每帧体积）。
     * 补齐后保持 H.264 要求 [SPS][PPS] 的前后顺序：帧里已有 SPS 时把 PPS 插在该 SPS 之后，
     * 而不是整段前置成 [PPS][SPS][IDR]。</p>
     *
     * @param data 一帧 Annex-B 访问单元
     * @param sps  缓存的 SPS（含起始码），可为 null
     * @param pps  缓存的 PPS（含起始码），可为 null
     * @return 补齐后的访问单元；无 IDR、参数集已齐或缓存为空时返回原数组
     */
    public static byte[] withParameterSets(byte[] data,byte[] sps,byte[] pps) {
        if(data==null || data.length==0 || (sps==null && pps==null))return data;
        if(!hasNal(data,5))return data;
        boolean hasSps=hasNal(data,7),hasPps=hasNal(data,8);
        boolean needSps=sps!=null && !hasSps,needPps=pps!=null && !hasPps;
        if(!needSps && !needPps)return data;
        if(needSps && !needPps) {
            // 帧里有 PPS 但没有 SPS：SPS 前置即可，顺序天然正确。
            return join(sps,data);
        }
        if(!needSps) {
            // 帧里有 SPS 但没有 PPS：插到该 SPS 之后，保持 [SPS][PPS] 顺序。
            int at=parameterEnd(data,7);
            if(at<0)return join(pps,data);
            ByteArrayOutputStream out=new ByteArrayOutputStream(data.length+pps.length);
            out.write(data,0,at);
            out.write(pps,0,pps.length);
            out.write(data,at,data.length-at);
            return out.toByteArray();
        }
        // 两个都缺：按 [SPS][PPS] 顺序前置。
        return join(join(sps,pps),data);
    }
    /** 返回第一个指定类型参数集 NAL 的结束偏移（不含），找不到返回 -1。 */
    private static int parameterEnd(byte[] data,int type) {
        for(int i=0;i<data.length-3;i++) {
            int prefix=startLength(data,i);
            if(prefix==0 || i+prefix>=data.length || (data[i+prefix]&31)!=type)continue;
            int end=i+prefix+1;
            while(end<data.length && startLength(data,end)==0)end++;
            return end;
        }
        return -1;
    }
    public static byte[] parameterSet(byte[] data, int type) {
        for (int i = 0; i < data.length - 3; i++) {
            int prefix = startLength(data, i);
            if (prefix == 0 || i + prefix >= data.length || (data[i + prefix] & 31) != type) continue;
            int end = i + prefix + 1;
            while (end < data.length && startLength(data, end) == 0) end++;
            return java.util.Arrays.copyOfRange(data, i, end);
        }
        return null;
    }
    private static int startLength(byte[] b,int i) {
        if(i+2<b.length && b[i]==0 && b[i+1]==0) {
            if(b[i+2]==1)return 3;
            if(i+3<b.length && b[i+2]==0 && b[i+3]==1)return 4;
        }
        return 0;
    }
}
