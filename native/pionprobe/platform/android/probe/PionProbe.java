package com.fadcam.fadrec.cast.probe;

/** Isolated verification target. Not on any Android production source path. */
public final class PionProbe {
    private PionProbe() {}
    public static void load(){System.loadLibrary("fadcast_probe");if(abi()!=0x46435001)throw new LinkageError("Not the confined probe ABI");}
    public static native int abi();
    public static native long reserve(byte[] authenticatedConfig);
    public static native int op(long handle,int op,byte[] input,byte[] output);
    public static native void close(long handle);
}
