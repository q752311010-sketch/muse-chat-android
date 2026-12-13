package com.jj.musechat;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;

import moe.shizuku.api.BinderContainer;

// Receives the Shizuku/Stellar server binder. The server only delivers it to
// apps that declare moe.shizuku.manager.permission.API_V23 and expose a
// provider with authority "<package>.shizuku"; the binder arrives wrapped in
// a moe.shizuku.api.BinderContainer parcelable under EXTRA_BINDER.
public class ShizukuBinderProvider extends ContentProvider {
    public static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";
    public static volatile IBinder binder;
    public static volatile int serverUid = -1;
    public static volatile int serverVersion = -1;
    public static volatile boolean permissionGranted = false;
    public static volatile long binderAt = 0;

    // IShizukuApplication stub: server calls bindApplication (AIDL id 1 ->
    // transaction 2) after attachApplication, and
    // dispatchRequestPermissionResult (id 2 -> transaction 3) after a
    // permission request is answered.
    static final Binder APP_BINDER = new Binder() {
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            try {
                data.enforceInterface("moe.shizuku.server.IShizukuApplication");
                if (code == 2) {
                    Bundle b = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
                    if (b != null) {
                        serverUid = b.getInt("shizuku:attach-reply-uid", -1);
                        serverVersion = b.getInt("shizuku:attach-reply-version", -1);
                        permissionGranted = b.getBoolean("shizuku:attach-reply-permission-granted", false);
                    }
                    return true;
                }
                if (code == 3) {
                    data.readInt();
                    Bundle b = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
                    if (b != null) permissionGranted = b.getBoolean("shizuku:request-permission-reply-allowed", false);
                    return true;
                }
            } catch (Exception e) { }
            return false;
        }
    };

    public boolean onCreate() { return true; }

    public Bundle call(String method, String arg, Bundle extras) {
        try {
            if ("sendBinder".equals(method) && extras != null) {
                extras.setClassLoader(BinderContainer.class.getClassLoader());
                BinderContainer c = extras.getParcelable(EXTRA_BINDER);
                if (c != null && c.binder != null) onBinder(c.binder);
                return new Bundle();
            }
            if ("getBinder".equals(method)) {
                if (binder == null || !binder.pingBinder()) return null;
                Bundle reply = new Bundle();
                reply.putParcelable(EXTRA_BINDER, new BinderContainer(binder));
                return reply;
            }
        } catch (Exception e) { }
        return null;
    }

    void onBinder(final IBinder b) {
        if (binder == b) return;
        binder = b;
        binderAt = System.currentTimeMillis();
        try {
            b.linkToDeath(new IBinder.DeathRecipient() {
                public void binderDied() {
                    if (binder == b) { binder = null; serverUid = -1; permissionGranted = false; }
                }
            }, 0);
        } catch (Exception e) { }
        // attachApplication (AIDL id 17 -> transaction 18): registers this
        // package with the server; without it permission checks fail.
        Parcel data = Parcel.obtain(); Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("moe.shizuku.server.IShizukuService");
            data.writeStrongBinder(APP_BINDER);
            Bundle args = new Bundle();
            args.putInt("shizuku:attach-api-version", 13);
            args.putString("shizuku:attach-package-name", getContext().getPackageName());
            data.writeInt(1);
            args.writeToParcel(data, 0);
            b.transact(18, data, reply, 0);
            reply.readException();
        } catch (Exception e) { }
        finally { data.recycle(); reply.recycle(); }
    }

    public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    public String getType(Uri u) { return null; }
    public Uri insert(Uri u, ContentValues v) { return null; }
    public int delete(Uri u, String s, String[] a) { return 0; }
    public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
