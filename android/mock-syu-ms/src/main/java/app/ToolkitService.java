package app;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.util.SparseArray;

/**
 * Server side of the FYT com.syu.ipc API (same descriptors and transaction codes as com.syu.ms 24.0705):
 *   IRemoteToolkit 1 = getRemoteModule(int)
 *   IRemoteModule  1 = cmd, 2 = get, 3 = register, 4 = unregister
 * Values come from pajero-sim via {@link SimLink}.
 */
public class ToolkitService extends Service {
    static final String DESC_TOOLKIT = "com.syu.ipc.IRemoteToolkit";
    static final String DESC_MODULE = "com.syu.ipc.IRemoteModule";
    private static final String TAG = "FakeSyuMs";

    private final SparseArray<ModuleBinder> modules = new SparseArray<>();

    private final Binder toolkit = new Binder() {
        {
            attachInterface(null, DESC_TOOLKIT);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(DESC_TOOLKIT);
                return true;
            }
            if (code == 1) {
                data.enforceInterface(DESC_TOOLKIT);
                int m = data.readInt();
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeStrongBinder(module(m));
                }
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    private synchronized ModuleBinder module(int m) {
        ModuleBinder b = modules.get(m);
        if (b == null) modules.put(m, b = new ModuleBinder(m));
        return b;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        SimLink.I.start();
    }

    @Override
    public IBinder onBind(Intent intent) {
        SimLink.I.start();
        return toolkit;
    }

    static final class ModuleBinder extends Binder {
        final int module;

        ModuleBinder(int module) {
            this.module = module;
            attachInterface(null, DESC_MODULE);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
                case INTERFACE_TRANSACTION:
                    if (reply != null) reply.writeString(DESC_MODULE);
                    return true;
                case 1: { // cmd
                    data.enforceInterface(DESC_MODULE);
                    int c = data.readInt();
                    int[] ints = data.createIntArray();
                    data.createFloatArray();
                    data.createStringArray();
                    Log.i(TAG, "cmd module=" + module + " code=" + c);
                    Log.i("MockSyuMs", "module " + module + " cmd(" + c + ", " + java.util.Arrays.toString(ints) + ")");
                    if (module == 7 && c == 1 && ints != null && ints.length >= 2) {
                        StandLink.I.send(String.format(java.util.Locale.US, "1B %02X %02X\n", ints[0] & 0xFF, ints[1] & 0xFF));
                        // synthetic canbox RX for the app's CANBUS 1019 tap (real com.syu.ms forwards box -> HU frames):
                        // stripped E3 form [CMD, LEN, D..] = box "ack" 0x1B with the item/value it got
                        SimLink.I.push(7, 1019, new int[]{0x1B, 0x02, ints[0] & 0xFF, ints[1] & 0xFF});
                    } else if (module == 7 && c == 2 && ints != null && ints.length >= 2) {
                        // XP bridge: raw E9-style chunks of a 2E frame with an arbitrary split, for the 1019 tap
                        int cs = ((0x84 + 2 + (ints[0] & 0xFF) + (ints[1] & 0xFF)) & 0xFF) ^ 0xFF;
                        SimLink.I.push(7, 1019, new int[]{0x2E, 0x84, 0x02});
                        SimLink.I.push(7, 1019, new int[]{ints[0] & 0xFF, ints[1] & 0xFF, cs});
                    } else if (module == 0 && c == 201) {
                        Log.i("MockSyuMs", "MAIN cmd 201 " + java.util.Arrays.toString(ints) + ": MCU protocol overlay (not emulated)");
                    } else if (module == 7 && c == 1015) {
                        StringBuilder sb = new StringBuilder("1015");
                        if (ints != null) for (int v : ints) sb.append(' ').append(v);
                        StandLink.I.send(sb.append('\n').toString());
                    }
                    SimLink.I.cmd(module, c, ints);
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                case 2: { // get
                    data.enforceInterface(DESC_MODULE);
                    int c = data.readInt();
                    data.createIntArray();
                    data.createFloatArray();
                    data.createStringArray();
                    SimLink.Val v = SimLink.I.get(module, c);
                    if (reply != null) {
                        reply.writeNoException();
                        if (v == null) {
                            reply.writeInt(0);
                        } else {
                            reply.writeInt(1);
                            reply.writeIntArray(v.ints);
                            reply.writeFloatArray(null);
                            reply.writeStringArray(v.str == null ? null : new String[]{v.str});
                        }
                    }
                    return true;
                }
                case 3: { // register(callback, code, update)
                    data.enforceInterface(DESC_MODULE);
                    IBinder cb = data.readStrongBinder();
                    int c = data.readInt();
                    int update = data.readInt();
                    if (cb != null) SimLink.I.register(module, c, cb, update != 0);
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                case 4: { // unregister(callback, code)
                    data.enforceInterface(DESC_MODULE);
                    IBinder cb = data.readStrongBinder();
                    int c = data.readInt();
                    if (cb != null) SimLink.I.unregister(module, c, cb);
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    }
}
