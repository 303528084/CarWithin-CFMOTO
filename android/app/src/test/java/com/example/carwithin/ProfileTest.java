package com.example.carwithin;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProfileTest {
    @Test public void experimentalNinebot43AndTailingHaveIndependentProfiles() {
        StreamProfile archived=StreamProfile.jpeg43();String stored=archived.encode();
        assertEquals(archived,StreamProfile.decode(stored));assertEquals(stored,StreamProfile.decode(stored).encode());
        assertEquals(StreamProfile.NINEBOT_JPEG43_ENABLED,archived.isAvailable());assertTrue(StreamProfile.tailing43().isAvailable());
        assertTrue(StreamProfile.defaults().isAvailable());assertTrue(StreamProfile.sevenInch().isAvailable());
        assertTrue(StreamProfile.sevenInch().label().contains("（实验）"));
    }
    @Test public void h264PresetsShareFrameRateAndBitrate() {
        StreamProfile five = StreamProfile.defaults();
        StreamProfile seven = StreamProfile.sevenInch();
        assertEquals(new StreamProfile(848,480,20,2000000,0,StreamProfile.Scale.FIT),five);
        assertEquals(new StreamProfile(1024,600,25,2000000,0,StreamProfile.Scale.FIT,StreamProfile.Codec.H264,80,StreamProfile.Transport.KCP),seven);
        assertEquals(StreamProfile.Transport.DIRECT,five.transport());
        assertEquals(StreamProfile.Transport.KCP,seven.transport());
        assertEquals(31,seven.avcLevel());
    }
    @Test public void transportSurvivesEncodeRoundTripAndLegacyConfigsStayDirect() {
        StreamProfile seven=StreamProfile.sevenInch();
        assertEquals(seven,StreamProfile.decode(seven.encode()));
        assertEquals(StreamProfile.Transport.DIRECT,StreamProfile.decode("848,480,20,2000000,0,0").transport());
        assertEquals(StreamProfile.Transport.DIRECT,StreamProfile.decode("848,480,20,2000000,0,0,0,80").transport());
    }

    @Test public void h264LevelAccountsForFrameRateAndMacroblockPadding() {
        assertFalse(StreamProfile.defaults().requiresLevel4());
        assertEquals(30,StreamProfile.defaults().avcLevel());
        assertEquals(30,new StreamProfile(848,480,20,1500000,0,StreamProfile.Scale.FIT).avcLevel());
        assertEquals(31,new StreamProfile(848,480,30,1500000,0,StreamProfile.Scale.FIT).avcLevel());
        assertTrue(new StreamProfile(1920,1080,20,3000000,0,StreamProfile.Scale.FIT).requiresLevel4());
    }
    @Test public void portraitFitsWithoutStretching() {
        assertArrayEquals(new float[]{264,0,584,480},StreamProfile.defaults().rect(640,960),.01f);
    }
    @Test public void cropFillsAndExtendsPastBounds() {
        StreamProfile p=new StreamProfile(848,480,20,1500000,0,StreamProfile.Scale.CROP);
        assertArrayEquals(new float[]{0,-396,848,876},p.rect(640,960),.01f);
    }
    @Test public void rotationChangesAspectBeforeFitting() {
        StreamProfile p=new StreamProfile(848,480,20,1500000,90,StreamProfile.Scale.FIT);
        assertArrayEquals(new float[]{64,0,784,480},p.rect(640,960),.01f);
    }
    @Test public void stretchUsesWholeCanvas() {
        StreamProfile p=new StreamProfile(800,480,10,1000000,0,StreamProfile.Scale.STRETCH);
        assertArrayEquals(new float[]{0,0,800,480},p.rect(640,960),.01f);
    }
    @Test(expected=IllegalArgumentException.class) public void oddSizeRejected(){new StreamProfile(849,480,20,1500000,0,StreamProfile.Scale.FIT);}
    @Test(expected=IllegalArgumentException.class) public void excessivePixelsRejected(){new StreamProfile(1920,1920,20,1500000,0,StreamProfile.Scale.FIT);}
    @Test public void candidateHintDoesNotImplyIdentityOrResolution() {
        assertTrue(DeviceCatalog.ninebotCandidate("DIRECT-9c4hTest"));
        assertTrue(DeviceCatalog.ninebotCandidate("DIRECT-9c4hOther"));
        assertFalse(DeviceCatalog.ninebotCandidate("DIRECT-9c4h"));
        assertFalse(DeviceCatalog.ninebotCandidate("DIRECT-YD001"));
        Target bound=new Target("DIRECT-9c4hTest","02:00:00:00:00:ab");
        assertFalse(bound.matches("DIRECT-9c4hOther","02:00:00:00:00:ac"));
    }
    @Test public void cfmotoPresetEncodesEvenRowsForH264() {
        StreamProfile p=StreamProfile.cfmoto62();
        assertEquals(1024,p.width());
        // 原生 1024×515，H.264 4:2:0 需要偶数行，因此按 1024×516 编码，媒体回应也报 1024×516。
        assertEquals(516,p.height());
        assertEquals(30,p.fps());
        assertEquals(4500000,p.bitrate());
        assertEquals(StreamProfile.Codec.H264,p.codec());
        assertEquals(StreamProfile.Transport.CFMOTO_PXC,p.transport());
        assertEquals(StreamProfile.Scale.FIT,p.scale());
        assertTrue(p.label().contains("春风"));
        assertTrue(p.isAvailable());
        assertEquals(31,p.avcLevel());
        assertEquals(p,StreamProfile.decode(p.encode()));
        assertEquals(p.encode(),StreamProfile.decode(p.encode()).encode());
    }
    @Test public void cfmotoTransportIsAppendedSoSavedOrdinalsStayValid() {
        StreamProfile.Transport[] values=StreamProfile.Transport.values();
        assertEquals(StreamProfile.Transport.CFMOTO_PXC,values[values.length-1]);
        assertEquals(0,StreamProfile.Transport.DIRECT.ordinal());
        assertEquals(1,StreamProfile.Transport.KCP.ordinal());
        assertEquals(2,StreamProfile.Transport.TAILING_TCP.ordinal());
        assertEquals(3,StreamProfile.Transport.ZEEHO_TCP.ordinal());
        assertEquals(StreamProfile.Transport.ZEEHO_TCP,StreamProfile.decode("1024,480,25,2500000,0,0,0,80,3").transport());
        assertEquals(StreamProfile.Transport.CFMOTO_PXC,StreamProfile.decode("1024,516,30,4500000,0,0,0,80,4").transport());
    }
    @Test public void cfmotoCandidatesAndModelWiring() {
        assertTrue(DeviceCatalog.cfmotoCandidate("CFMOTO-1A2B3C"));
        assertTrue(DeviceCatalog.cfmotoCandidate("cfmoto-0f0f0f"));
        assertTrue(DeviceCatalog.cfmotoCandidate("MotoPlay-1234"));
        assertFalse(DeviceCatalog.cfmotoCandidate("ZEEHO-abcdef"));
        assertFalse(DeviceCatalog.cfmotoCandidate("TL-DASH-000001"));
        assertFalse(DeviceCatalog.cfmotoCandidate(null));
        assertTrue(InstrumentModel.CFMOTO_SIX.matches("CFMOTO-1A2B3C"));
        assertFalse(InstrumentModel.CFMOTO_SIX.matches("ZEEHO-abcdef"));
        assertEquals("春风 6.2 寸",InstrumentModel.CFMOTO_SIX.getTitle());
        assertEquals(StreamProfile.cfmoto62(),InstrumentModel.CFMOTO_SIX.getProfile());
    }
    @Test(expected=IllegalArgumentException.class) public void cfmotoCannotUseJpeg() {
        new StreamProfile(1024,516,30,4500000,0,StreamProfile.Scale.FIT,StreamProfile.Codec.JPEG,80,StreamProfile.Transport.CFMOTO_PXC);
    }
    @Test(expected=IllegalArgumentException.class) public void cfmotoPresetRejectsOddEncodeHeight() {
        new StreamProfile(1024,515,30,4500000,0,StreamProfile.Scale.FIT,StreamProfile.Codec.H264,80,StreamProfile.Transport.CFMOTO_PXC);
    }
}
