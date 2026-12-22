package android.os;
import java.util.ArrayList;
public final class HwParcel {
    public native void writeInterfaceToken(String s);
    public native void enforceInterface(String s);
    public native void writeStrongBinder(IHwBinder b);
    public native void writeInt8Vector(ArrayList<Byte> b);
    public native ArrayList<Byte> readInt8Vector();
    public native void writeStringVector(ArrayList<String> v);
    public native void writeString(String s);
    public native int readInt32();
    public native void writeStatus(int status);
    public native void send();
    public native void verifySuccess() throws RemoteException;
    public native void releaseTemporaryStorage();
    public native void release();
}
