package com.example.carwithin;

import org.junit.Test;
import java.io.*;
import java.nio.*;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.Assert.*;

/**
 * 春风 CFMOTO 6.2 寸 PXC 帧级测试。
 *
 * <p>覆盖范围只到“线上字节”这一层：10922 的 SN 校验应答、10921 的采集配置 16→17、
 * 10920 的逐帧应答。会话编排（端口监听、身份签名）由 TailingConnection 承担，
 * 需要真机才能验证，这里不假造通过结论。</p>
 */
public class CfmotoProtocolTest {
    /** 仪表下发的采集配置：原生 1024×515 / 30FPS / 编码字段 0 / 扩展标记 1，取值来自 iOS 抓包。 */
    private static byte[] capturePayload(int width,int height,int fps,int encoder,int extension) {
        byte[] payload=new byte[32];
        ByteBuffer b=ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short)width).putShort((short)height).putInt(fps).putInt(encoder);
        payload[29]=(byte)extension;
        return payload;
    }
    @Test public void captureConfigurationReportsEncodeSizeNotNativeSize()throws Exception {
        TailingProtocol.Capture capture=TailingProtocol.capture(capturePayload(1024,515,30,0,1));
        assertEquals(1024,capture.width());
        assertEquals(515,capture.height());
        assertEquals(30,capture.fps());
        // 编码字段为 0 时按 H.264(2) 回应，和 iOS captureConfiguration 一致。
        assertEquals(2,capture.encoder());
        assertEquals(1,capture.extension());
        assertEquals(1024,TailingProtocol.evenWidth(capture.width()));
        assertEquals(516,TailingProtocol.evenHeight(capture.height()));

        byte[] reply=TailingProtocol.captureReply(capture,StreamProfile.cfmoto62().width(),StreamProfile.cfmoto62().height());
        assertEquals(9,reply.length);
        ByteBuffer b=ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(2,b.getInt());
        assertEquals(1024,b.getShort()&65535);
        assertEquals(516,b.getShort()&65535);
        assertEquals(1,b.get());
    }
    @Test public void captureConfigurationAcceptsShortPayloadsAndKeepsGivenEncoder()throws Exception {
        byte[] shortPayload=new byte[4];ByteBuffer.wrap(shortPayload).order(ByteOrder.LITTLE_ENDIAN).putShort((short)1024).putShort((short)516);
        TailingProtocol.Capture capture=TailingProtocol.capture(shortPayload);
        assertEquals(1024,capture.width());
        assertEquals(516,capture.height());
        assertEquals(0,capture.fps());
        assertEquals(2,capture.encoder());
        assertEquals(0,capture.extension());

        TailingProtocol.Capture h264=TailingProtocol.capture(capturePayload(1024,515,25,3,0));
        assertEquals(3,h264.encoder());
    }
    @Test public void evenAlignedSizeIsNotRePadded() {
        assertEquals(516,TailingProtocol.evenHeight(516));
        assertEquals(1024,TailingProtocol.evenWidth(1024));
        assertEquals(514,TailingProtocol.evenWidth(515));
    }
    @Test(expected=IOException.class) public void captureConfigurationRejectsTruncatedSize()throws Exception {
        TailingProtocol.capture(new byte[2]);
    }
    @Test(expected=IOException.class) public void captureConfigurationRejectsUnsafeDimensions()throws Exception {
        TailingProtocol.capture(capturePayload(4096,2160,30,2,0));
    }
    @Test public void captureReplyIsFramedAsCommand17()throws Exception {
        TailingProtocol.Capture capture=TailingProtocol.capture(capturePayload(1024,515,30,2,0));
        byte[] frame=TailingProtocol.auxiliary(17,0x1234abcd,TailingProtocol.captureReply(capture,1024,516));
        TailingProtocol.Auxiliary request=TailingProtocol.readAuxiliary(new ByteArrayInputStream(frame));
        assertEquals(17,request.command());
        assertEquals(0x1234abcd,request.token());
        assertEquals(9,request.payload().length);
    }
    @Test public void serialNumberCheckRepliesEmptyAckThenResult()throws Exception {
        // 仪表请求 0x103e0 {sn:"12345"}
        byte[] request=TailingProtocol.message(0x103e0,"{\"sn\":\"12345\"}");
        ByteArrayOutputStream wire=new ByteArrayOutputStream();
        wire.write(request);
        // 本机应答：先空的 0x103e1，再主动推 0x201c0。
        wire.write(TailingProtocol.message(0x103e1,null));
        wire.write(TailingProtocol.message(0x201c0,TailingProtocol.serialResult("12345")));

        InputStream in=new ByteArrayInputStream(wire.toByteArray());
        TailingProtocol.Message check=TailingProtocol.read(in,true);
        assertEquals(0x103e0,check.command());
        assertTrue(new String(check.payload(),"UTF-8").contains("12345"));
        TailingProtocol.Message ack=TailingProtocol.read(in,true);
        assertEquals(0x103e1,ack.command());
        assertEquals(0,ack.payload().length);
        TailingProtocol.Message result=TailingProtocol.read(in,true);
        assertEquals(0x201c0,result.command());
        String body=new String(result.payload(),"UTF-8");
        assertTrue(body.contains("\"isOk\":true"));
        assertTrue(body.contains("\"errCode\":0"));
        assertTrue(body.contains("\"id\":\"12345\""));
        assertTrue(body.contains("\"client_set\":\"easy_conn\""));
        assertEquals(-1,in.read());
    }
    @Test public void serialResultAlwaysQuotesId() {
        // 与 iOS PxcConnection.checkSerialNumber 一致：sn 先字符串化，id 永远是 JSON 字符串。
        // 数字写法（"id":12345）在 SN 零填充时会变成非法 JSON（前导 0），因此不作数字直通。
        assertEquals("{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"12345\",\"client_set\":\"easy_conn\"}",
            TailingProtocol.serialResult("12345"));
        assertEquals("{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"000012345\",\"client_set\":\"easy_conn\"}",
            TailingProtocol.serialResult("000012345"));
        assertEquals("{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"A1-B2\",\"client_set\":\"easy_conn\"}",
            TailingProtocol.serialResult("A1-B2"));
        assertEquals("{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"\",\"client_set\":\"easy_conn\"}",
            TailingProtocol.serialResult(""));
        assertEquals("{\"isOk\":true,\"errCode\":0,\"errMsg\":\"\",\"id\":\"a\\\"b\",\"client_set\":\"easy_conn\"}",
            TailingProtocol.serialResult("a\"b"));
    }
    @Test public void serialResultQuotesZeroPaddedIdAsValidJson() {
        // Bug 正例：零填充 SN 若走数字直通会写成 "id":000012345，前导零在 JSON 数字文法里非法，
        // 仪表一旦严格解析就整条 0x201c0 失败 → SN 校验不过 → 握手断。
        String body=TailingProtocol.serialResult("000012345");
        Map<String,String> members=flatJsonObject(body); // 非法 JSON 会在此抛异常
        assertEquals("\"000012345\"",members.get("id"));
        assertEquals("\"easy_conn\"",members.get("client_set"));
        assertEquals("0",members.get("errCode"));
        assertEquals("true",members.get("isOk"));
        assertEquals("\"\"",members.get("errMsg"));
        // 负数前导零同样必须加引号。
        assertEquals("\"-0012\"",flatJsonObject(TailingProtocol.serialResult("-0012")).get("id"));
    }
    @Test public void frameRequestIsCommand114OnTheVideoPort() {
        assertTrue(TailingProtocol.frameRequest(new TailingProtocol.Auxiliary(114,0,new byte[0])));
        assertTrue(TailingProtocol.frameRequest(new TailingProtocol.Auxiliary(114,7,new byte[0])));
        assertFalse(TailingProtocol.frameRequest(new TailingProtocol.Auxiliary(113,0,new byte[0])));
        assertFalse(TailingProtocol.frameRequest(null));
    }
    @Test public void videoFrameIsLengthPrefixedAnnexBWithoutExtraPreamble()throws Exception {
        byte[] accessUnit={0,0,0,1,0x65,0x11,0x22,0,0,0,1,0x41,0x33};
        byte[] packet=TailingProtocol.h264Frame(accessUnit);
        assertEquals(4+accessUnit.length,packet.length);
        assertEquals(accessUnit.length,ByteBuffer.wrap(Arrays.copyOf(packet,4)).order(ByteOrder.LITTLE_ENDIAN).getInt());
        assertArrayEquals(accessUnit,Arrays.copyOfRange(packet,4,packet.length));
    }
    @Test public void videoFrameNormalisesThreeByteStartCodeToFourBytes()throws Exception {
        // iOS 参考实现只认 4 字节起始码（PxcConnection.sendH264），春风分支统一归一化。
        byte[] threeByte={0,0,1,0x65,0x11,0x22};
        byte[] normalised=TailingProtocol.h264Frame(threeByte);
        assertEquals(4+threeByte.length+1,normalised.length);
        assertArrayEquals(new byte[]{0,0,0,1,0x65,0x11,0x22},Arrays.copyOfRange(normalised,4,normalised.length));
        byte[] fourByte={0,0,0,1,0x65,0x11};
        assertEquals(4+fourByte.length,TailingProtocol.h264Frame(fourByte).length);
        assertArrayEquals(fourByte,Arrays.copyOfRange(TailingProtocol.h264Frame(fourByte),4,4+fourByte.length));
    }
    @Test(expected=IOException.class) public void videoFrameWithoutStartCodeIsRejected()throws Exception {
        TailingProtocol.h264Frame(new byte[]{0,2,0,3,4,5});
    }
    @Test public void videoRequestRoundTripsThroughAuxiliaryReader()throws Exception {
        // 仪表在 10920 上发的 114 请求就是 size=0 的配套帧头部。
        byte[] wire=TailingProtocol.auxiliary(114,0,null);
        assertArrayEquals(new byte[]{114,0,0,0,0,0,0,0},wire);
        TailingProtocol.Auxiliary request=TailingProtocol.readAuxiliary(new ByteArrayInputStream(wire));
        assertEquals(114,request.command());
        assertTrue(TailingProtocol.frameRequest(request));
    }

    // ===== 以下为 SN 回包的 JSON 校验工具 =====
    // 单测跑在 JVM 上，classpath 里只有 android.jar 的桩实现，org.json.JSONObject 会抛
    // "Method ... not mocked"，因此这里用一个极简 JSON 校验器代替：只接受扁平对象 +
    // 字符串/数字/布尔/null 值，严格按 RFC 8259 的数字文法（不允许前导零），足以判定
    // SN 回包是否为合法 JSON。

    /** 解析扁平 JSON 对象，返回 键 → 原始字面量（字符串带引号）。非法 JSON 抛 IllegalArgumentException。 */
    private static Map<String,String> flatJsonObject(String text) {
        Map<String,String> members=new LinkedHashMap<>();
        int i=skipSpace(text,0);
        if(i>=text.length()||text.charAt(i)!='{')throw new IllegalArgumentException("缺少 {");
        i=skipSpace(text,i+1);
        if(i<text.length()&&text.charAt(i)=='}')i++;
        else {
            while(true) {
                int[] after=new int[1];
                String key=readJsonString(text,i,after);
                i=skipSpace(text,after[0]);
                if(i>=text.length()||text.charAt(i)!=':')throw new IllegalArgumentException("缺少冒号");
                i=skipSpace(text,i+1);
                String value;
                if(i<text.length()&&text.charAt(i)=='"') {
                    value=readJsonString(text,i,after);
                    i=after[0];
                } else {
                    int start=i;
                    while(i<text.length()&&text.charAt(i)!=','&&text.charAt(i)!='}')i++;
                    value=text.substring(start,i).trim();
                    if(!value.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?|true|false|null"))
                        throw new IllegalArgumentException("非法字面量："+value);
                }
                members.put(unquote(key),value);
                i=skipSpace(text,i);
                if(i>=text.length())throw new IllegalArgumentException("对象未闭合");
                if(text.charAt(i)==','){i=skipSpace(text,i+1);continue;}
                if(text.charAt(i)=='}'){i++;break;}
                throw new IllegalArgumentException("成员分隔符非法："+text.charAt(i));
            }
        }
        if(skipSpace(text,i)!=text.length())throw new IllegalArgumentException("尾部有多余内容");
        return members;
    }
    /** 读一个 JSON 字符串字面量（含引号），校验转义与控制字符，返回原文。 */
    private static String readJsonString(String text,int at,int[] next) {
        StringBuilder raw=new StringBuilder().append('"');int i=at+1;
        while(i<text.length()) {
            char c=text.charAt(i++);
            if(c=='"'){raw.append('"');next[0]=i;return raw.toString();}
            if(c=='\\') {
                if(i>=text.length())throw new IllegalArgumentException("转义不完整");
                char escape=text.charAt(i++);
                if("\"\\/bfnrtu".indexOf(escape)<0)throw new IllegalArgumentException("非法转义："+escape);
                raw.append('\\').append(escape);
            } else if(c<0x20) throw new IllegalArgumentException("字符串内有未转义控制字符");
            else raw.append(c);
        }
        throw new IllegalArgumentException("字符串未闭合");
    }
    private static int skipSpace(String text,int at) {
        int i=at;
        while(i<text.length()&&Character.isWhitespace(text.charAt(i)))i++;
        return i;
    }
    private static String unquote(String raw) {
        return raw.substring(1,raw.length()-1);
    }
}
