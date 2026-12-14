package app;

import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import android.util.SparseArray;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Connection to pajero-sim (TCP newline-JSON) + value cache + registered IModuleCallback binders.
 *   sim -> app : {"t":"upd","m":7,"c":121,"i":[11],"s":"..."}
 *   app -> sim : {"t":"cmd","m":7,"c":2,"i":[7,5]}
 */
public final class SimLink {
    private static final String TAG = "FakeSyuMs";
    public static final String DESC_CALLBACK = "com.syu.ipc.IModuleCallback";
    public static final SimLink I = new SimLink();

    public static final class Val {
        public int[] ints;
        public String str;
    }

    private final SparseArray<SparseArray<Val>> cache = new SparseArray<>();
    /** indexed values (module 4 per-band / per-speaker): module -> code -> key -> value */
    private final SparseArray<SparseArray<SparseArray<Val>>> icache = new SparseArray<>();
    private final SparseArray<SparseArray<List<IBinder>>> callbacks = new SparseArray<>();
    private volatile OutputStream out;
    private volatile boolean started;
    public volatile String status = "не підключено";
    public volatile long updates;

    public String host = "10.0.2.2";
    public int port = 7700;

    public synchronized void start() {
        if (started) return;
        started = true;
        new Thread(this::loop, "sim-link").start();
    }

    private void loop() {
        while (true) {
            try (Socket s = new Socket()) {
                status = "підключення до " + host + ":" + port + "…";
                s.connect(new InetSocketAddress(host, port), 3000);
                out = s.getOutputStream();
                send("{\"t\":\"hello\"}");
                status = "підключено до pajero-sim " + host + ":" + port;
                BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), Charset.forName("UTF-8")));
                String line;
                while ((line = r.readLine()) != null) handle(line);
            } catch (Exception e) {
                status = "немає зв'язку з pajero-sim: " + e.getMessage();
            }
            out = null;
            try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
        }
    }

    private void handle(String line) {
        try {
            JSONObject j = new JSONObject(line);
            if (!"upd".equals(j.optString("t"))) return;
            int m = j.optInt("m", 7), c = j.getInt("c");
            Val v = new Val();
            JSONArray a = j.optJSONArray("i");
            v.ints = new int[a == null ? 0 : a.length()];
            for (int k = 0; k < v.ints.length; k++) v.ints[k] = a.getInt(k);
            v.str = j.has("s") ? j.getString("s") : null;
            synchronized (this) {
                SparseArray<Val> mc = cache.get(m);
                if (mc == null) cache.put(m, mc = new SparseArray<>());
                mc.put(c, v);
                if (j.has("k")) {
                    SparseArray<SparseArray<Val>> im = icache.get(m);
                    if (im == null) icache.put(m, im = new SparseArray<>());
                    SparseArray<Val> ic = im.get(c);
                    if (ic == null) im.put(c, ic = new SparseArray<>());
                    ic.put(j.getInt("k"), v);
                }
            }
            updates++;
            dispatch(m, c, v);
        } catch (Exception e) {
            Log.w(TAG, "bad line: " + line, e);
        }
    }

    public synchronized Val get(int m, int c) {
        SparseArray<Val> mc = cache.get(m);
        return mc == null ? null : mc.get(c);
    }

    public void send(String json) {
        OutputStream o = out;
        if (o == null) return;
        try {
            synchronized (this) {
                o.write((json + "\n").getBytes(Charset.forName("UTF-8")));
                o.flush();
            }
        } catch (Exception e) {
            Log.w(TAG, "send failed", e);
        }
    }

    public void cmd(int module, int code, int[] ints) {
        StringBuilder sb = new StringBuilder("{\"t\":\"cmd\",\"m\":").append(module).append(",\"c\":").append(code).append(",\"i\":[");
        if (ints != null) for (int k = 0; k < ints.length; k++) sb.append(k == 0 ? "" : ",").append(ints[k]);
        sb.append("]}");
        send(sb.toString());
    }

    public void register(int m, int code, IBinder cb, boolean pushNow) {
        synchronized (this) {
            SparseArray<List<IBinder>> mc = callbacks.get(m);
            if (mc == null) callbacks.put(m, mc = new SparseArray<>());
            List<IBinder> l = mc.get(code);
            if (l == null) mc.put(code, l = new ArrayList<>());
            if (!l.contains(cb)) l.add(cb);
        }
        if (pushNow) {
            List<Val> all = new ArrayList<>();
            synchronized (this) {
                SparseArray<SparseArray<Val>> im = icache.get(m);
                SparseArray<Val> ic = im == null ? null : im.get(code);
                if (ic != null) for (int k = 0; k < ic.size(); k++) all.add(ic.valueAt(k));
            }
            if (all.isEmpty()) {
                Val v = get(m, code);
                if (v != null) all.add(v);
            }
            for (Val v : all) deliver(cb, code, v);
        }
    }

    public synchronized void unregister(int m, int code, IBinder cb) {
        SparseArray<List<IBinder>> mc = callbacks.get(m);
        if (mc == null) return;
        List<IBinder> l = mc.get(code);
        if (l != null) l.remove(cb);
    }

    /** Push an update to registered callbacks without caching it (no replay on register), e.g. canbox RX 1019. */
    public void push(int m, int code, int[] ints) {
        Val v = new Val();
        v.ints = ints;
        dispatch(m, code, v);
    }

    private void dispatch(int m, int code, Val v) {
        List<IBinder> copy;
        synchronized (this) {
            SparseArray<List<IBinder>> mc = callbacks.get(m);
            List<IBinder> l = mc == null ? null : mc.get(code);
            if (l == null || l.isEmpty()) return;
            copy = new ArrayList<>(l);
        }
        for (IBinder b : copy) {
            if (!deliver(b, code, v)) unregister(m, code, b);
        }
    }

    private static boolean deliver(IBinder b, int code, Val v) {
        Parcel d = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC_CALLBACK);
            d.writeInt(code);
            d.writeIntArray(v.ints);
            d.writeFloatArray(null);
            d.writeStringArray(v.str == null ? null : new String[]{v.str});
            b.transact(1, d, null, IBinder.FLAG_ONEWAY);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            d.recycle();
        }
    }
}
