package in.otrail;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExtensionsSwipeTest {
  @Test public void mapCenterRemainsAvailableForPanning() {
    assertFalse(ExtensionsSwipe.startsInBand(360, 720, 2));
    assertTrue(ExtensionsSwipe.startsInBand(48, 720, 2));
    assertFalse(ExtensionsSwipe.startsInBand(100, 240, 3));
  }

  @Test public void capturesRightwardMotionPastTouchSlop() {
    assertTrue(ExtensionsSwipe.opens(130, -20, 2));
    assertFalse(ExtensionsSwipe.opens(7, 0, 8));
    assertFalse(ExtensionsSwipe.opens(-130, 0, 2));
    assertFalse(ExtensionsSwipe.opens(80, 130, 8));
  }
}
