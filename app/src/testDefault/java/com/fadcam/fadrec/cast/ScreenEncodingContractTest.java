package com.fadcam.fadrec.cast;
import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import org.junit.Test;

public class ScreenEncodingContractTest {
  @Test
  public void onlyParameterSetsSurviveCodecConfiguration() throws Exception {
    byte[] config = {0, 0, 0, 1, 0x67, 0x42, (byte)0xc0, 10,
                     1, 0, 0, 0, 1,    0x68, 1};
    byte[] full = java.util.Arrays.copyOf(config, config.length + 6);
    System.arraycopy(new byte[] {0, 0, 0, 1, 0x65, 1}, 0, full, config.length,
                     6);
    assertArrayEquals(config, AvcSurfaceInput.parameters(full));
    assertArrayEquals(
        new byte[] {0, 0, 0, 1, 0x41, 1},
        AvcSurfaceInput.annex(ByteBuffer.wrap(new byte[] {0, 0, 0, 2, 0x41, 1}),
                              false));
    assertThrows(
        IOException.class,
        ()
            -> AvcSurfaceInput.annex(
                ByteBuffer.wrap(new byte[] {0, 0, 0, 9, 0x41, 1}), false));
  }
  @Test
  public void screenshotAndProfilesArePartOfScreenPolicy() throws Exception {
    assertEquals(3, PionEpoch.policy("1080p30", false));
    assertEquals(131, PionEpoch.policy("1080p30", true) & 255);
    assertThrows(IOException.class, () -> PionEpoch.policy("bars30", true));
  }
}
