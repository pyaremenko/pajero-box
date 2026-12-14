package com.pajero.sound.ipc

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import com.pajero.sound.data.LogcatTap
import com.pajero.sound.data.TrafficLog

/**
 * Binder proxies for the FYT system service com.syu.ms (app.ToolkitService).
 * Descriptors and transaction codes verified against com.syu.ms 24.0705:
 *   IRemoteToolkit 1 = getRemoteModule(int)
 *   IRemoteModule  1 = cmd, 2 = get, 3 = register, 4 = unregister
 *   IModuleCallback 1 = update(int code, int[], float[], String[])
 */
object SyuIpc {
    const val DESC_TOOLKIT = "com.syu.ipc.IRemoteToolkit"
    const val DESC_MODULE = "com.syu.ipc.IRemoteModule"
    const val DESC_CALLBACK = "com.syu.ipc.IModuleCallback"

    const val MODULE_MAIN = 0
    const val MODULE_SOUND = 4
    const val MODULE_CANBUS = 7
    const val MODULE_CAN_UP = 14

    class Toolkit(private val remote: IBinder) {
        fun module(code: Int): Module? {
            val d = Parcel.obtain()
            val r = Parcel.obtain()
            try {
                TrafficLog.note("IPC", ">> TOOLKIT getRemoteModule($code)")
                d.writeInterfaceToken(DESC_TOOLKIT)
                d.writeInt(code)
                remote.transact(1, d, r, 0)
                r.readException()
                val m = r.readStrongBinder()?.let { Module(it, code) }
                TrafficLog.note("IPC", "<< TOOLKIT getRemoteModule($code) = ${if (m != null) "module ${TrafficLog.moduleName(code)}" else "null"}")
                return m
            } catch (t: Throwable) {
                TrafficLog.error("IPC", "TOOLKIT getRemoteModule($code) failed", t)
                throw t
            } finally {
                r.recycle(); d.recycle()
            }
        }
    }

    class Module(private val remote: IBinder, val code: Int) {
        fun cmd(cmd: Int, ints: IntArray?, flts: FloatArray? = null, strs: Array<String?>? = null) {
            TrafficLog.out(code, "cmd", cmd, ints, flts, strs)
            val d = Parcel.obtain()
            try {
                d.writeInterfaceToken(DESC_MODULE)
                d.writeInt(cmd)
                d.writeIntArray(ints)
                d.writeFloatArray(flts)
                d.writeStringArray(strs)
                remote.transact(1, d, null, IBinder.FLAG_ONEWAY)
            } catch (t: Throwable) {
                TrafficLog.error("IPC", "${TrafficLog.moduleName(code)} cmd $cmd transact failed", t)
                throw t
            } finally {
                d.recycle()
            }
        }

        fun register(cb: Callback, update: Int) = regUnreg(3, cb, update, true)
        fun unregister(cb: Callback, update: Int) = regUnreg(4, cb, update, false)

        private fun regUnreg(tx: Int, cb: Callback, update: Int, withFlag: Boolean) {
            TrafficLog.outBare(code, if (tx == 3) "register" else "unregister", update)
            val d = Parcel.obtain()
            try {
                d.writeInterfaceToken(DESC_MODULE)
                d.writeStrongBinder(cb)
                d.writeInt(update)
                if (withFlag) d.writeInt(1)
                remote.transact(tx, d, null, IBinder.FLAG_ONEWAY)
            } catch (t: Throwable) {
                TrafficLog.error("IPC", "${TrafficLog.moduleName(code)} ${if (tx == 3) "register" else "unregister"} $update failed", t)
                throw t
            } finally {
                d.recycle()
            }
        }
    }

    /** Local IModuleCallback stub. [onUpdate] runs on a binder thread. */
    class Callback(
        val module: Int,
        private val onUpdate: (module: Int, code: Int, ints: IntArray?, flts: FloatArray?, strs: Array<String?>?) -> Unit,
    ) : Binder() {
        init {
            attachInterface(null, DESC_CALLBACK)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESC_CALLBACK); return true
            }
            if (code == 1) {
                // never let an unexpected parcel layout from a newer com.syu.ms kill the app
                LogcatTap.addPid(getCallingPid())
                val start = data.dataPosition()
                try {
                    data.enforceInterface(DESC_CALLBACK)
                    val c = data.readInt()
                    val ints = data.createIntArray()
                    val flts = data.createFloatArray()
                    @Suppress("UNCHECKED_CAST")
                    val strs = data.createStringArray() as Array<String?>?
                    TrafficLog.inp(module, c, ints, flts, strs)
                    onUpdate(module, c, ints, flts, strs)
                } catch (t: Throwable) {
                    // raw parcel bytes for offline analysis (marshall() refuses parcels holding binders/fds)
                    val raw = runCatching { data.setDataPosition(start); TrafficLog.hex(data.marshall()) }.getOrElse { "n/a ($it)" }
                    TrafficLog.error("IPC", "${TrafficLog.moduleName(module)} callback parse failed, raw parcel: $raw", t)
                    android.util.Log.w("PajeroSound", "callback parse failed", t)
                }
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }
}
