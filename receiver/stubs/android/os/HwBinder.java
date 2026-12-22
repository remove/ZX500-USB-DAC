package android.os;
public abstract class HwBinder implements IHwBinder {
    public static native IHwBinder getService(String fqname, String instance) throws RemoteException;
    public static native void configureRpcThreadpool(long threads, boolean callerWillJoin);
    public native void transact(int code, HwParcel req, HwParcel reply, int flags) throws RemoteException;
    public abstract void onTransact(int code, HwParcel req, HwParcel reply, int flags) throws RemoteException;
}
