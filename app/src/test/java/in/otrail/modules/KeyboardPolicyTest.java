package in.otrail.modules;

import android.view.InputDevice;
import in.otrail.extensions.cls.KbControls;
import org.junit.Test;
import static org.junit.Assert.*;

public class KeyboardPolicyTest {
  @Test public void detectsTypingCapabilityAcrossTransports() {
    int source=InputDevice.SOURCE_KEYBOARD, alphabetic=InputDevice.KEYBOARD_TYPE_ALPHABETIC;
    assertTrue(KeyboardState.typingDevice(false,true,source,alphabetic));
    assertTrue(KeyboardState.typingDevice(false,true,source | InputDevice.SOURCE_MOUSE,alphabetic));
    assertFalse(KeyboardState.typingDevice(true,true,source,alphabetic));
    assertFalse(KeyboardState.typingDevice(false,false,source,alphabetic));
    assertFalse(KeyboardState.typingDevice(false,true,source,InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC));
    assertFalse(KeyboardState.typingDevice(false,true,InputDevice.SOURCE_TOUCHSCREEN,alphabetic));
  }
  @Test public void editorCaptionsMatchBoundLetters() {
    assertEquals("Save(s)",KbControls.label(KbControls.SAVE));
    for(String command:KbControls.KEYS){
      String caption=KbControls.label(command);
      assertTrue(caption.endsWith(")"));
      assertEquals(command,KbControls.commandForKey(caption.charAt(caption.length()-2)));
    }
  }
}
