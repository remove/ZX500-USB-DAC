package android.os;
public interface IHwBinder {
    interface DeathRecipient {}
    void transact(int code, HwParcel req, HwParcel reply, int flags) throws RemoteException;
}
