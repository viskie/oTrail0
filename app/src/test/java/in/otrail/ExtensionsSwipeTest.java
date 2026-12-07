package in.otrail;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExtensionsSwipeTest {
  @Test public void mapCenterRemainsAvailableForPanning() {
    assertFalse(ExtensionsSwipe.startsInBand(360, 720, 2));
    assertTrue(ExtensionsSwipe.startsInBand(580, 720, 2));
    assertFalse(ExtensionsSwipe.startsInBand(100, 240, 3));
  }

  @Test public void requiresDeliberateLeftSwipeAtDeviceDensity() {
    assertTrue(ExtensionsSwipe.opens(130, -20, 2));
    assertFalse(ExtensionsSwipe.opens(85, 0, 2));
    assertFalse(ExtensionsSwipe.opens(-130, 0, 2));
    assertFalse(ExtensionsSwipe.opens(130, 80, 2));
  }
}
