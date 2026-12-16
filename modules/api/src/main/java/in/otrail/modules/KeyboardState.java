package in.otrail.modules;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.input.InputManager;
import android.view.InputDevice;

/**
 * Shared keyboard metric for the host and downloaded modules.
 *
 * <p>A connected physical or Bluetooth keyboard wins over every on-screen keyboard.
 * The host blocks the stock soft keyboard and the in-app KB on every activity while this
 * class reports a hardware keyboard. The metric is serialized in one preferences file so
 * all modules and the host read the same state.</p>
 */
public final class KeyboardState {
  private static final String PREFS = "keyboard-metric";
  public static final int SOURCE_NONE = 0, SOURCE_PHYSICAL = 1, SOURCE_BLUETOOTH = 2;

  private KeyboardState() {}

  /** True when a physical or Bluetooth keyboard is connected. */
  public static boolean hardwareKeyboard(Context context) {
    return source(context) != SOURCE_NONE;
  }

  /** Return SOURCE_NONE, SOURCE_PHYSICAL or SOURCE_BLUETOOTH. */
  public static int source(Context context) {
    if (context == null) return SOURCE_NONE;
    InputManager manager = context.getSystemService(InputManager.class);
    if (manager == null) return SOURCE_NONE;
    for (int id : manager.getInputDeviceIds()) {
      InputDevice device = manager.getInputDevice(id);
      if (device != null && typingDevice(device.isVirtual(), device.isEnabled(),
          device.getSources(), device.getKeyboardType())) {
        // Both USB and Bluetooth HID keyboards satisfy this public capability check.
        return SOURCE_PHYSICAL;
      }
    }
    return SOURCE_NONE;
  }

  static boolean typingDevice(boolean virtual,boolean enabled,int sources,int type) {
    return !virtual && enabled && (sources & InputDevice.SOURCE_KEYBOARD)==InputDevice.SOURCE_KEYBOARD
        && type==InputDevice.KEYBOARD_TYPE_ALPHABETIC;
  }

  /** Serialize the current metric into shared preferences and return the text form. */
  public static String metric(Context context) {
    int code = source(context);
    String name = code == SOURCE_BLUETOOTH ? "bluetooth"
        : code == SOURCE_PHYSICAL ? "physical" : "none";
    String value = "hardware=" + (code == SOURCE_NONE ? 0 : 1) + ";source=" + name;
    if (context != null) {
      try {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putBoolean("hardware", code != SOURCE_NONE)
            .putInt("source", code).putString("metric", value).apply();
      } catch (RuntimeException ignored) {
      }
    }
    return value;
  }

  /** True when the last serialized metric reported a hardware keyboard. */
  public static boolean serializedHardware(Context context) {
    if (context == null) return false;
    return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean("hardware", false);
  }
}
