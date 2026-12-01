package com.example.carwithin;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

/** Independently implemented from the Android TL-DASH-V2 wire capture. */
public final class TailingProtocol {
    private TailingProtocol() {}
    public record Message(int command,byte[] payload) {}
    public record Auxiliary(int command,int token,byte[] payload) {}
    public static Auxiliary readAuxiliary(InputStream in)throws IOException {
        ByteBuffer b=ByteBuffer.wrap(exact(in,8)).order(ByteOrder.LITTLE_ENDIAN);
        int command=b.getShort()&65535,size=b.getShort()&65535,token=b.getInt();
        if(size>8192)throw new IOException("配套帧超出支持长度");
        return new Auxiliary(command,token,exact(in,size));
    }
    /** 调整底层流的读超时。生产代码传 {@code socket::setSoTimeout}，单测传记录调用的 lambda。 */
    public interface ReadTimeout { void apply(int millis)throws IOException; }
    /**
     * 春风（10920）逐帧请求读取：<b>两段各自计时</b>的有限读超时。
     *
     * <ul>
     *   <li><b>第一段（等首字节）</b>：用 {@code idleMillis}。超时时一个字节都没被消费，
     *       所以可以安全地重试下一拍。</li>
     *   <li><b>第二段（读帧头 + 载荷）</b>：首字节到达后换成<b>另一个有限的</b>
     *       {@code remainderMillis}。这里既不能设 0（无限等待 → 会话无声挂死、一条日志都没有），
     *       也不能放弃这一帧（首字节已消费，放弃等于丢字节、后续帧永久错位），
     *       所以中段停流唯一正确的结局是抛错结束会话。</li>
     * </ul>
     *
     * <p>为什么不能整段设一个超时：{@link #readAuxiliary(InputStream)} 是「8 字节头 + 载荷」两段读，
     * 一次累积的截止时间若落在帧头中间，已消费的半截字节会随异常丢弃，下一次解析从错位处开始，
     * 报出的却是「逐帧请求格式不匹配」这种与真实原因无关的文案。两段各自计时同时也修掉了
     * 「首字节在第 4.9 秒才到、剩余 7 字节只剩 0.1 秒」的必失败情形。</p>
     *
     * <p>注意：「要么完整、要么零消费」只对<b>第一段</b>成立；第二段是「要么读完整、
     * 要么终止会话」。改动这个语义前请先读 {@code AuxiliaryReadTimeoutTest} 里的护栏。</p>
     *
     * @param in              视频通道输入流
     * @param timeout         读超时调节器，为 null 时退回整段超时的旧行为
     * @param idleMillis      等待首字节的毫秒数（必须为正）
     * @param remainderMillis 首字节到达后读完帧头/载荷的毫秒数（必须为正，两段各重新计时）
     * @throws java.net.SocketTimeoutException 首字节到来前超时（此时未消费任何字节），
     *                                         或首字节已到但帧头/载荷没读完（会话必须终止）
     * @throws EOFException                   仪表关闭了视频通道
     * @throws IllegalArgumentException       任一超时非正数
     */
    public static Auxiliary readAuxiliary(InputStream in,ReadTimeout timeout,int idleMillis,int remainderMillis)throws IOException {
        if(timeout==null)return readAuxiliary(in);
        if(idleMillis<=0)throw new IllegalArgumentException("首字节读超时必须为正数");
        // 0 等于无限等待：首字节已消费后中段停流会让会话无声挂死（无日志、无报错），
        // 所以这个坑必须从 API 层封死，防止以后有人把它改回 0。
        if(remainderMillis<=0)throw new IllegalArgumentException("剩余字节读超时必须为正数（0 会让中段停流变成无声挂死）");
        timeout.apply(idleMillis);
        int first;
        try {
            // 单字节 read()：无数据时按 soTimeout 抛异常且不消费任何字节。
            first=in.read();
        } catch(java.net.SocketTimeoutException e) {
            java.net.SocketTimeoutException timeoutError=new java.net.SocketTimeoutException("等待仪表拉帧超时（"+idleMillis+" 毫秒）");
            timeoutError.initCause(e);
            throw timeoutError;
        }
        if(first<0)throw new EOFException("视频通道已关闭，仪表停止拉帧");
        // 换一个重新计时的有限截止时间：首字节已经消费，放弃这一帧就等于丢字节、后续永久错位，
        // 所以中段停流只能结束会话；但绝不能用 0（无限等待），否则会话无声挂死、一条日志都没有。
        // 两段各自计时也修掉了旧行为：首字节在第 4.9s 才到时，剩余 7 字节不再只剩 0.1s。
        timeout.apply(remainderMillis);
        byte[] head=new byte[8];head[0]=(byte)first;readFully(in,head,1,7);
        ByteBuffer b=ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        int command=b.getShort()&65535,size=b.getShort()&65535,token=b.getInt();
        if(size>8192)throw new IOException("配套帧超出支持长度");
        byte[] payload=new byte[size];readFully(in,payload,0,size);
        return new Auxiliary(command,token,payload);
    }
    /** 读满 len 字节到 b 的 offset 处；EOF 抛 {@link EOFException}，中段停流抛阶段明确的超时。 */
    private static void readFully(InputStream in,byte[] b,int offset,int len)throws IOException {
        int at=offset;
        while(at<offset+len) {
            int n;
            try {
                n=in.read(b,at,offset+len-at);
            } catch(java.net.SocketTimeoutException e) {
                // 与「等待仪表拉帧超时」区分开：这里首字节已消费，属于断流，必须结束会话。
                java.net.SocketTimeoutException timeoutError=new java.net.SocketTimeoutException(
                        "帧头/载荷未读完（剩余 "+(offset+len-at)+" 字节），会话终止");
                timeoutError.initCause(e);
                throw timeoutError;
            }
            if(n<0)throw new EOFException("视频通道已关闭，仪表停止拉帧");
            at+=n;
        }
    }
    public static byte[] auxiliary(int command,int token,byte[] payload) {
        int size=payload==null?0:payload.length;
        if(size>8192)throw new IllegalArgumentException("配套帧超出支持长度");
        ByteBuffer b=ByteBuffer.allocate(8+size).order(ByteOrder.LITTLE_ENDIAN).putShort((short)command).putShort((short)size).putInt(token);
        if(size>0)b.put(payload);return b.array();
    }
    public static byte[] message(int command,String json) {
        byte[] payload=json==null?new byte[0]:json.getBytes(StandardCharsets.UTF_8);
        int size=16+payload.length;
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).putInt(command).putInt(size)
                .putInt(command^size).putInt(0).put(payload).array();
    }
    public static Message read(InputStream in)throws IOException {
        return read(in,false);
    }
    static Message read(InputStream in,boolean allowInstrumentTag)throws IOException {
        byte[] h=exact(in,16);ByteBuffer b=ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        int command=b.getInt(),size=b.getInt(),check=b.getInt(),reserved=b.getInt();
        if(size<16||size>65536||check!=(command^size)||(!allowInstrumentTag&&reserved!=0))
            throw new IOException("PXC 控制帧格式不匹配，命令 0x"+Integer.toHexString(command));
        return new Message(command,exact(in,size-16));
    }
    public static byte[] exact(InputStream in,int size)throws IOException {
        byte[] b=new byte[size];int offset=0;
        while(offset<size){int n=in.read(b,offset,size-offset);if(n<0)throw new EOFException("仪表连接已关闭");offset+=n;}
        return b;
    }
    public static void writeJpeg(OutputStream out,byte[] jpeg)throws IOException {
        if(jpeg.length<4||jpeg[0]!=(byte)255||jpeg[1]!=(byte)216||jpeg[jpeg.length-2]!=(byte)255||jpeg[jpeg.length-1]!=(byte)217)
            throw new IOException("JPEG帧不完整");
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(jpeg.length).array());out.write(jpeg);out.flush();
    }
    public static boolean feedback(byte[] b){return b.length==8&&ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getLong()==0x72;}
    public static int auxiliarySize(byte[] head)throws IOException {
        if(head.length!=8)throw new IOException("台铃配套通道头部长度不符");
        ByteBuffer h=ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);int packed=h.getInt(),reserved=h.getInt(),size=packed>>>16;
        if((packed&65535)!=16||reserved!=0||size<32||size>4096)throw new IOException("台铃配套通道头部与协议不符");
        return size;
    }
    // ---------------------------------------------------------------- CFMOTO PXC 6.2 inch
    /** 10921 上 command 16 携带的采集参数。前 4 字节是两个 LE uint16 原生宽高（1024×515），
     *  offset 4 是 LE uint32 帧率，offset 8 是 LE uint32 编码字段，第 30 字节是扩展标记。 */
    public record Capture(int width,int height,int fps,int encoder,byte extension) {}
    public static final int CAPTURE_MIN=240,CAPTURE_MAX_WIDTH=1920,CAPTURE_MAX_HEIGHT=1080;
    /** 解析春风采集配置；尺寸按 iOS CfmotoProfile 的安全范围校验，只保证偶数不做 16 对齐。 */
    public static Capture capture(byte[] payload)throws IOException {
        if(payload==null||payload.length<4)throw new IOException("春风媒体配置缺少完整尺寸");
        ByteBuffer b=ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        int width=b.getShort(0)&65535,height=b.getShort(2)&65535;
        if(width<CAPTURE_MIN||width>CAPTURE_MAX_WIDTH||height<CAPTURE_MIN||height>CAPTURE_MAX_HEIGHT)
            throw new IOException("仪表媒体尺寸超出安全范围："+width+"×"+height);
        int fps=payload.length>=8?b.getInt(4):0;
        int raw=payload.length>=12?b.getInt(8):0;
        byte extension=payload.length>=30?payload[29]:0;
        // iOS 参考实现：编码字段为 0 时按 2（H.264）回应，字段本身不是 0/2 的枚举。
        return new Capture(width,height,fps,raw==0?2:raw,extension);
    }
    /** 1024×515 这类奇数高按偶数补齐（H.264 4:2:0），宽也按偶数取整。 */
    public static int evenWidth(int width){return width&~1;}
    public static int evenHeight(int height){return (height&1)==0?height:height+1;}
    /** command 17 的载荷：LE uint32 编码字段 + LE uint16 编码宽 + LE uint16 编码高 + 扩展标记。 */
    public static byte[] captureReply(Capture capture,int encodeWidth,int encodeHeight) {
        if(capture==null)throw new IllegalArgumentException("采集参数缺失");
        if(encodeWidth<CAPTURE_MIN||encodeWidth>CAPTURE_MAX_WIDTH||encodeHeight<CAPTURE_MIN||encodeHeight>CAPTURE_MAX_HEIGHT)
            throw new IllegalArgumentException("回应尺寸超出安全范围");
        return ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(capture.encoder()).putShort((short)encodeWidth).putShort((short)encodeHeight)
                .put(capture.extension()).array();
    }
    /** command 0x201c0 的 SN 校验结果，字段与 iOS checkSerialNumber 一致。 */
    public static String serialResult(String sn) {
        return "{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":"+jsonString(sn)+",\"client_set\":\"easy_conn\"}";
    }
    /** SN 一律作为 JSON 字符串发出，与 iOS 参考实现（PxcConnection.checkSerialNumber：
     *  `let sn = object["sn"].map { "\($0)" } ?? ""`）一致；纯数字字符串也必须加引号，
     *  否则零填充 SN（"000012345"）会产出非法 JSON 数字字面量，仪表侧解析失败即 SN 校验失败。 */
    private static String jsonString(String value) {
        if(value==null||value.isEmpty())return "\"\"";
        StringBuilder out=new StringBuilder(value.length()+8).append('"');
        for(int i=0;i<value.length();i++) {
            char c=value.charAt(i);
            switch(c) {
                case '"':out.append("\\\"");break;
                case '\\':out.append("\\\\");break;
                case '\n':out.append("\\n");break;
                case '\r':out.append("\\r");break;
                case '\t':out.append("\\t");break;
                default:
                    if(c<0x20)out.append(String.format("\\u%04x",(int)c));else out.append(c);
            }
        }
        return out.append('"').toString();
    }
    /** 10920 视频：LE uint32 长度 + AnnexB 访问单元（没有极核的 8 字节前置）。
     *  编码器可能给 3 字节或 4 字节起始码；iOS 参考实现只认 4 字节（PxcConnection.sendH264），
     *  这里把 3 字节起始码归一化成 4 字节，避免仪表按 4 字节扫描时漏掉帧头。 */
    public static byte[] h264Frame(byte[] annexB)throws IOException {
        if(annexB==null||annexB.length<4||annexB.length>8*1024*1024)
            throw new IOException("H.264 AnnexB 帧无效或过长");
        boolean start=annexB[0]==0&&annexB[1]==0&&(annexB[2]==1||(annexB[2]==0&&annexB[3]==1));
        if(!start)throw new IOException("H.264 AnnexB 帧缺少起始码");
        if(annexB[2]==1) {
            // 3 字节起始码 00 00 01 → 补一个 0 变成 00 00 00 01，后面的 NAL 原样接上。
            byte[] four=new byte[annexB.length+1];
            four[3]=1;
            System.arraycopy(annexB,3,four,4,annexB.length-3);
            return ByteBuffer.allocate(4+four.length).order(ByteOrder.LITTLE_ENDIAN).putInt(four.length).put(four).array();
        }
        return ByteBuffer.allocate(4+annexB.length).order(ByteOrder.LITTLE_ENDIAN).putInt(annexB.length).put(annexB).array();
    }
    /** 春风逐帧请求：仪表在 10920 上发 command 114，载荷为空。 */
    public static boolean frameRequest(Auxiliary request) {
        return request!=null && request.command()==114;
    }
}
