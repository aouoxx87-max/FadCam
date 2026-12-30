package com.fadcam.fadrec.cast.screen;
/** Only the internal screen library implements this namespace. */
public final class ScreenNative {
  private ScreenNative() {}
  public static void load() {
    System.loadLibrary("fadcast_screen");
    if (abi() != 0x46435302)
      throw new LinkageError("Wrong internal screen ABI");
  }
  public static native int abi();
  public static native long reserve(byte[] config);
  public static native int op(long handle, int op, byte[] input, byte[] output);
  public static native int push(long handle, long ptsUs, byte[] annexB);
  public static native void close(long handle);
}
