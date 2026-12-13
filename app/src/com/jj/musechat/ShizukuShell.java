package com.jj.musechat;

import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

// Real shell execution through the Shizuku/Stellar server (uid 2000 shell,
// or 0 if the server was started as root). Transaction codes are the AIDL
// method ids from IShizukuService.aidl plus IBinder.FIRST_CALL_TRANSACTION:
// getVersion=3, getUid=4, newProcess=8, requestPermission=15,
// checkSelfPermission=16. IRemoteProcess codes: getOutputStream=1,
// getInputStream=2, getErrorStream=3, waitFor=4, exitValue=5, destroy=6,
// alive=7, waitForTimeout=8.
public class ShizukuShell {
    static final String DESC = "moe.shizuku.server.IShizukuService";
    static final String PROC_DESC = "moe.shizuku.server.IRemoteProcess";

    public static boolean binderAlive() {
        IBinder b = ShizukuBinderProvider.binder;
        return b != null && b.pingBinder();
    }

    static int callInt(int code) {
        IBinder b = ShizukuBinderProvider.binder;
        if (b == null || !b.pingBinder()) return -999;
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC);
            if (!b.transact(code, data, reply, 0)) return -998;
            reply.readException();
            return reply.readInt();
        } catch (Exception e) { return -997; }
        finally { data.recycle(); reply.recycle(); }
    }

    public static boolean granted() {
        int r = callInt(16);
        if (r == 1) ShizukuBinderProvider.permissionGranted = true;
        return r == 1;
    }

    public static int serverUid() {
        int uid = callInt(4);
        if (uid >= 0) ShizukuBinderProvider.serverUid = uid;
        return uid;
    }

    public static boolean requestPermission(int requestCode) {
        IBinder b = ShizukuBinderProvider.binder;
        if (b == null || !b.pingBinder()) return false;
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC);
            data.writeInt(requestCode);
            boolean ok = b.transact(15, data, reply, 0);
            reply.readException();
            return ok;
        } catch (Exception e) { return false; }
        finally { data.recycle(); reply.recycle(); }
    }

    static ParcelFileDescriptor procStream(IBinder proc, int code) {
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PROC_DESC);
            if (!proc.transact(code, data, reply, 0)) return null;
            reply.readException();
            return reply.readTypedObject(ParcelFileDescriptor.CREATOR);
        } catch (Exception e) { return null; }
        finally { data.recycle(); reply.recycle(); }
    }

    static boolean procBool(IBinder proc, int code, long timeoutMs) {
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PROC_DESC);
            if (code == 8) { data.writeLong(timeoutMs); data.writeString("MILLISECONDS"); }
            if (!proc.transact(code, data, reply, 0)) return false;
            reply.readException();
            return reply.readInt() != 0;
        } catch (Exception e) { return false; }
        finally { data.recycle(); reply.recycle(); }
    }

    static int procInt(IBinder proc, int code) {
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PROC_DESC);
            if (!proc.transact(code, data, reply, 0)) return -999;
            reply.readException();
            return reply.readInt();
        } catch (Exception e) { return -998; }
        finally { data.recycle(); reply.recycle(); }
    }

    static void procVoid(IBinder proc, int code) {
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PROC_DESC);
            proc.transact(code, data, reply, 0);
            reply.readException();
        } catch (Exception e) { }
        finally { data.recycle(); reply.recycle(); }
    }

    // Runs a shell command as shell uid. Returns exit code + output, or an
    // error string starting with 执行失败.
    public static String exec(String command, long timeoutMs) {
        IBinder b = ShizukuBinderProvider.binder;
        if (b == null || !b.pingBinder()) return "执行失败：Shizuku/Stellar 服务未连接（先在 Shizuku 或 Stellar 里启动服务）";
        if (!granted()) return "执行失败：Shizuku/Stellar 未授权（在设置里点授权，或在 Stellar 授权应用里允许 Muse隧道）";
        IBinder proc = null;
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC);
            data.writeStringArray(new String[]{"sh", "-c", command});
            data.writeStringArray(null);
            data.writeString(null);
            if (!b.transact(8, data, reply, 0)) return "执行失败：newProcess 无响应";
            reply.readException();
            proc = reply.readStrongBinder();
        } catch (Exception e) {
            return "执行失败：" + e.getMessage();
        } finally { data.recycle(); reply.recycle(); }
        if (proc == null) return "执行失败：没拿到远程进程";

        final ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        final ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        Thread t1 = pump(procStream(proc, 2), outBuf);
        Thread t2 = pump(procStream(proc, 3), errBuf);
        boolean finished = procBool(proc, 8, timeoutMs);
        if (!finished) procVoid(proc, 6);
        try { if (t1 != null) t1.join(2000); } catch (Exception e) { }
        try { if (t2 != null) t2.join(2000); } catch (Exception e) { }
        int exit = finished ? procInt(proc, 5) : -1;
        String out, err;
        try { out = new String(outBuf.toByteArray(), "UTF-8").trim(); } catch (Exception e) { out = ""; }
        try { err = new String(errBuf.toByteArray(), "UTF-8").trim(); } catch (Exception e) { err = ""; }
        StringBuilder sb = new StringBuilder();
        sb.append("exit=").append(exit);
        if (!finished) sb.append("（超时已终止）");
        if (out.length() > 0) sb.append("\n").append(out);
        if (err.length() > 0) sb.append("\n[stderr] ").append(err);
        String s = sb.toString();
        if (s.length() > 3000) s = s.substring(0, 3000);
        return s;
    }

    static Thread pump(final ParcelFileDescriptor pfd, final ByteArrayOutputStream buf) {
        if (pfd == null) return null;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                    byte[] b = new byte[8192]; int n;
                    while ((n = is.read(b)) > 0) {
                        synchronized (buf) { if (buf.size() < 65536) buf.write(b, 0, n); }
                    }
                    is.close();
                } catch (Exception e) { }
            }
        });
        t.setDaemon(true); t.start();
        return t;
    }
}
