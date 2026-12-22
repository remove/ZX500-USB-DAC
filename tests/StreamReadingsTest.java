package com.zx.dac;
public class StreamReadingsTest {
    public static void main(String[] args) {
        StreamReadings m=new StreamReadings();
        assert m.usb(384000,"0","12.0")==0;
        assert m.usb(384000,"0","13.0")==0;
        assert m.usb(384000,"384000","14.0")==18432000;
        assert m.usb(48000,"512","15.1")==0;
        assert m.usb(48000,"48512","16.1")==2304000;
        assert m.usb(48000,"0","17.1")==0;
        assert m.usb(48000,"","18.1")==0;
        assert m.usb(48000,"0","0.000000000")==0;
        assert m.usb(48000,"5200","1797905008.300000000")==0;
        assert m.usb(48000,"58000","1797905009.400000000")==2304000;
        assert m.usb(48000,"58000","1797905009.400000000")==0;
        assert StreamReadings.fresh(1000,2000);
        assert !StreamReadings.fresh(1000,3100);
        assert !StreamReadings.fresh(0,20);
        assert StreamReadings.bitrate(18432000).equals("18.43 Mbps");
        assert StreamReadings.bitrate(384000).equals("384 kbps");
        System.out.println("USB readings PASS");
    }
}
