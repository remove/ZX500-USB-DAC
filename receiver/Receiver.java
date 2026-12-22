package zx;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.HwBinder;
import android.os.IHwBinder;
import android.os.IHwInterface;
import android.os.HwParcel;
import android.os.SystemClock;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

// Android 9 framework HIDL client. Never install the compile-only android.os stubs.
public final class Receiver extends HwBinder {
    private static final String HAL = "android.hardware.bluetooth@1.0::IBluetoothHci";
    private static final String CALLBACK = HAL + "Callbacks";
    private static final String BASE = "android.hidl.base@1.0::IBase";
    private final CountDownLatch initialized = new CountDownLatch(1);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ArrayBlockingQueue<byte[]> input = new ArrayBlockingQueue<>(256);
    private final ArrayBlockingQueue<byte[]> audio = new ArrayBlockingQueue<>(40);
    private volatile int initStatus = -1;
    private volatile boolean ready;
    private volatile boolean shutdown;
    private IHwBinder hal;
    private Process child;
    private volatile int dropped;
    private final StreamStats stats = new StreamStats();
    // tmpfs only. The shell reads one complete snapshot, never the media log.
    private final File snapshot = new File("/dev/.zx-bt-status");
    private void publish() throws IOException {
        File tmp = new File(snapshot.getPath()+".tmp");
        try (FileOutputStream f = new FileOutputStream(tmp)) {
            f.write(stats.snapshot().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(snapshot)) throw new IOException("Bluetooth status update failed");
    }

    public IHwInterface queryLocalInterface(String s) { return null; }
    public boolean linkToDeath(IHwBinder.DeathRecipient r, long cookie) { return true; }
    public boolean unlinkToDeath(IHwBinder.DeathRecipient r) { return true; }

    public void onTransact(int code, HwParcel req, HwParcel reply, int flags) {
        if (code >= 1 && code <= 4) {
            req.enforceInterface(CALLBACK);
            if (code == 1) {
                initStatus = req.readInt32();
                initialized.countDown();
            } else if (code == 2 || code == 3) {
                ArrayList<Byte> data = req.readInt8Vector();
                int n = data.size();
                if (n <= 1699) {
                    byte[] packet = new byte[n+3];
                    packet[0] = (byte)(code == 2 ? 4 : 2);
                    packet[1] = (byte)(n>>8);
                    packet[2] = (byte)n;
                    for (int i=0;i<n;i++) packet[i+3] = data.get(i);
                    if (!input.offer(packet)) shutdown = true;
                }
            }
            if ((flags & 1) == 0) {
                reply.writeStatus(0);
                reply.send();
            }
        } else if ((flags & 1) == 0) {
            req.enforceInterface(BASE);
            reply.writeStatus(0);
            if (code == 256067662) reply.writeStringVector(new ArrayList<>(Arrays.asList(CALLBACK,BASE)));
            if (code == 256136003) reply.writeString(CALLBACK);
            reply.send();
        }
    }

    private void call(int code, byte[] data) throws Exception {
        HwParcel req = new HwParcel();
        HwParcel reply = new HwParcel();
        try {
            req.writeInterfaceToken(HAL);
            if (code == 1) req.writeStrongBinder(this);
            if (data != null) {
                ArrayList<Byte> packet = new ArrayList<>(data.length);
                for (byte b: data) packet.add(b);
                req.writeInt8Vector(packet);
            }
            hal.transact(code,req,reply,0);
            reply.verifySuccess();
        } finally {
            req.releaseTemporaryStorage();
            reply.release();
        }
    }

    private void feed() {
        try (OutputStream out = child.getOutputStream()) {
            while (!shutdown) {
                out.write(input.take());
                out.flush();
            }
        } catch (Exception e) {
            if (!shutdown) e.printStackTrace();
            shutdown = true;
        }
    }

    private void play() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        AudioTrack track = null;
        int hz = 0;
        try {
            while (!shutdown) {
                byte[] p = audio.take();
                if (p.length == 4) {
                    hz = ((p[1]&255)<<16) | ((p[2]&255)<<8) | (p[3]&255);
                    if (track != null) { track.pause(); track.flush(); track.release(); track = null; }
                    continue;
                }
                if (p.length == 0) {
                    if (track != null) { track.pause(); track.flush(); track.release(); track = null; }
                    continue;
                }
                if (track == null) {
                    int mask = AudioFormat.CHANNEL_OUT_STEREO;
                    int fmt = AudioFormat.ENCODING_PCM_FLOAT;
                    int min = AudioTrack.getMinBufferSize(hz, mask, fmt);
                    if (min <= 0) throw new IOException("AudioTrack unsupported: "+hz);
                    // Round the 125 ms buffer up to a full stereo float frame.
                    int bufferBytes = (Math.max(min*2, hz) + 7) & ~7;
                    track = new AudioTrack(AudioManager.STREAM_MUSIC, hz, mask, fmt,
                        bufferBytes, AudioTrack.MODE_STREAM);
                    if (track.getState() != AudioTrack.STATE_INITIALIZED) throw new IOException("AudioTrack init");
                    track.play();
                    System.err.println("OUTPUT "+hz+" Hz stereo float");
                }
                ByteBuffer b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
                while (b.hasRemaining() && !shutdown) {
                    int count = track.write(b, b.remaining(), AudioTrack.WRITE_BLOCKING);
                    if (count <= 0) throw new IOException("AudioTrack.write "+count);
                }
            }
        } catch (Exception e) {
            if (!shutdown) e.printStackTrace();
            shutdown = true;
        } finally {
            if (track != null) track.release();
        }
    }

    private void close() {
        if (!closed.compareAndSet(false,true)) return;
        shutdown = true;
        if (child != null) child.destroy();
        snapshot.delete();
        if (hal != null) {
            try { call(5,null); System.err.println("HAL closed"); }
            catch (Exception e) { e.printStackTrace(); }
        }
    }

    private static void launch(Runnable action) {
        Thread t = new Thread(action);
        t.setDaemon(true);
        t.start();
    }

    private void run(String dir, String mode) throws Exception {
        HwBinder.configureRpcThreadpool(3,false);
        hal = HwBinder.getService(HAL,"default");
        if (hal == null) throw new IOException("HCI HAL unavailable");
        Runtime.getRuntime().addShutdownHook(new Thread(this::close));
        call(1,null);
        if (!initialized.await(12, TimeUnit.SECONDS) || initStatus != 0)
            throw new IOException("HCI initialization failed: "+initStatus);
        System.err.println("HAL initialized");
        child = new ProcessBuilder(dir+"/zx-sink",mode).directory(new File(dir,"bonds"))
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        launch(this::feed);
        launch(this::play);
        long start = SystemClock.elapsedRealtime();
        launch(() -> {
            File stop = new File(dir,"stop");
            File pair = new File(dir,"pair");
            while (!shutdown) {
                SystemClock.sleep(500);
                if (ready && pair.delete() && !input.offer(new byte[]{13,0,0}))
                    System.err.println("Pairing request queue full");
                if (stop.exists() || (!ready && SystemClock.elapsedRealtime()-start > 15000)) break;
            }
            shutdown = true;
            child.destroy();
        });
        DataInputStream in = new DataInputStream(new BufferedInputStream(child.getInputStream()));
        while (!shutdown) {
            int type;
            try { type = in.read(); }
            catch (InterruptedIOException e) {
                if (shutdown) break;
                throw e;
            }
            if (type == -1) break;
            int len = in.readUnsignedShort();
            byte[] packet = new byte[len];
            in.readFully(packet);
            if (stats.event(type,packet,SystemClock.elapsedRealtime())) publish();
            if (type >= 1 && type <= 3 && len <= 1699) call(type+1,packet);
            else if (type == 8) ready = true;
            else if (type >= 9 && type <= 12) continue;
            else if ((type==5 && len==5) || (type==7 && len==0)) {
                audio.clear();
                audio.add(type==5 ? Arrays.copyOf(packet,4) : packet);
            } else if (type==6 && len>0 && (len&7)==0) {
                if (!audio.offer(packet) && ++dropped%100 == 1)
                    System.err.println("Audio queue overflows: "+dropped);
            } else throw new IOException("Bad worker packet: "+type+" size "+len);
        }
        if (!new File(dir,"stop").exists()) throw new IOException("Receiver stopped unexpectedly");
    }

    public static void main(String[] args) {
        int rc = 0;
        Receiver receiver = new Receiver();
        try { receiver.run(args[0],args[1]); }
        catch (Throwable e) { e.printStackTrace(); rc = 1; }
        finally { receiver.close(); }
        System.exit(rc);
    }
}
