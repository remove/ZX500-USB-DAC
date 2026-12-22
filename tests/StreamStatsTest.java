package zx;

import java.nio.charset.StandardCharsets;

public class StreamStatsTest {
    static void require(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
    public static void main(String[] args) {
        StreamStats stats = new StreamStats();
        byte[] empty = {};
        stats.event(8,empty,10);
        require(stats.snapshot().contains("BTPAIR=0\n"),"startup must not open pairing");
        stats.event(11,new byte[]{1},20);
        require(stats.snapshot().contains("BTPAIR=1\n"),"manual pairing");
        stats.event(11,new byte[]{0},30);
        require(stats.snapshot().contains("BTPAIR=0\n"),"pairing ended");
        stats.event(9,"\0手机\nMODE=DAC".getBytes(StandardCharsets.UTF_8),100);
        require(!stats.snapshot().contains("\nMODE="), "remote name injected a field");
        stats.event(5,new byte[]{1,1,119,0,0},200); // LDAC 96000
        byte[] packet = {3,(byte)222}; // 990 bytes every 8 ms
        for(int i=0; i<400; ++i) stats.event(12,packet,300+i*8);
        String s=stats.snapshot();
        require(s.contains("BTRATE=96000\n") && s.contains("BTBPS=990000\n"),s);
        stats.event(9,"\1iPhone".getBytes(StandardCharsets.UTF_8),3500);
        stats.event(10,new byte[]{1,2,0,(byte)172,68},3510);
        s=stats.snapshot();
        require(s.contains("BTOTHER=iPhone\n") && s.contains("BTBPS=990000\n") && s.contains("BTCODEC=LDAC"),s);
        stats.event(7,empty,3600);
        require(stats.snapshot().contains("BTBPS=0\n") && stats.snapshot().contains("BTCODEC=LDAC"),"pause");
        stats.event(5,new byte[]{3,0,(byte)187,(byte)128,1},3700);
        for(int i=0;i<180;i++) stats.event(12,new byte[]{1,(byte)224},4000+i*10);
        s=stats.snapshot();
        require(s.contains("BTBPS=384000\n") && s.contains("BTCODEC=aptX"),s);
        require(s.contains("BTNAME=iPhone\n") && s.contains("BTOTHER=手机 "),s);
        stats.event(9,new byte[]{0},8000);
        require(stats.snapshot().contains("BTBPS=384000\n"),"standby disconnect");
        stats.event(12,packet,9000);
        require(stats.snapshot().contains("BTBPS=0\n"), "gap");
        stats.event(9,new byte[]{1},9100);
        stats.event(11,empty,9200);
        require(stats.snapshot().contains("BTNAME=\nBTOTHER=\nBTSLOT=1\nBTMULTI=1\nBTCODEC=\nBTRATE=0\nBTBPS=0\nBTLAST=0\nBTPAIR=0\n"),"disconnect");
        System.out.println("Bluetooth metrics PASS");
    }
}
