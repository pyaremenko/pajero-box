package app;

import android.util.Log;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Forwards Hiworld box commands to the MT08 firmware web stand (Python, host 127.0.0.1:7720 = 10.0.2.2:7720 from
 * the emulator) as text lines:
 *   CANBUS cmd(1,{a,b})   -> "1B AA BB\n" (hex)
 *   CANBUS cmd(1015,{..}) -> "1015 i0 i1 ...\n"
 * Lazy persistent connection on its own thread; the IPC thread only enqueues (never blocks). Lines are dropped
 * while the stand is not running. The stand answers with "RX hex hex ...\n" lines = box -> HU UART bytes, pushed
 * to the app as raw CANBUS 1019 chunks (what the real com.syu.ms does in E9 mode), e.g. the PJ4 status frame 7A.
 */
public final class StandLink {
    private static final String TAG = "MockSyuMs";
    public static final StandLink I = new StandLink();

    public String host = "10.0.2.2";
    public int port = 7720;

    private final LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>(256);
    private boolean started;

    public void send(String line) {
        start();
        if (!q.offer(line)) Log.w(TAG, "stand queue full, dropping: " + line.trim());
    }

    private synchronized void start() {
        if (started) return;
        started = true;
        Thread t = new Thread(this::loop, "stand-link");
        t.setDaemon(true);
        t.start();
    }

    private static void readRx(java.io.InputStream in) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, Charset.forName("US-ASCII")))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.trim().split("\\s+");
                if (p.length < 2 || !p[0].equals("RX")) continue;
                int[] b = new int[p.length - 1];
                for (int i = 1; i < p.length; i++) b[i - 1] = Integer.parseInt(p[i], 16) & 0xFF;
                SimLink.I.push(7, 1019, b);
            }
        } catch (Exception e) {
            Log.d(TAG, "stand rx closed: " + e.getMessage());
        }
    }

    private void loop() {
        while (true) {
            String line;
            try {
                line = q.take();
            } catch (InterruptedException e) {
                return;
            }
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), 1500);
                s.setTcpNoDelay(true);
                OutputStream out = s.getOutputStream();
                Log.i(TAG, "stand connected " + host + ":" + port);
                final java.io.InputStream in = s.getInputStream();
                Thread rd = new Thread(() -> readRx(in), "stand-rx");
                rd.setDaemon(true);
                rd.start();
                while (true) {
                    out.write(line.getBytes(Charset.forName("US-ASCII")));
                    out.flush();
                    line = q.take();
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                // stand not running: drop this line and whatever piled up, retry on the next command
                Log.d(TAG, "stand not reachable (" + e.getMessage() + "), dropped: " + line.trim());
                q.clear();
                try { TimeUnit.MILLISECONDS.sleep(500); } catch (InterruptedException ie) { return; }
            }
        }
    }
}
