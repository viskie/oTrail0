package in.otrail.extensions.cls;

import android.app.Activity;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import in.otrail.UiConfig;
import java.util.function.Consumer;

/**
 * Shared keyboard control map for the host and downloaded modules.
 *
 * <p>Each command has one Ctrl+letter shortcut. The label of the button carries the same
 * shortcut, so the key shown on the button is the key that runs the command. In-app
 * keyboard keys do not use this helper; they keep their plain key labels.</p>
 */
public final class KbControls {
  private KbControls() {}

  public static final String UNDO = "UNDO";
  public static final String REDO = "REDO";
  public static final String INDENT = "INDENT";
  public static final String OUTDENT = "OUTDENT";
  public static final String COMMENT = "COMMENT";
  public static final String FIND = "FIND";
  public static final String WRAP = "WRAP";
  public static final String LANGUAGE = "LANGUAGE";
  public static final String SAVE = "SAVE";
  public static final String SAVE_AS = "SAVE AS";
  public static final String NEW_DOCX = "NEW DOCX";
  public static final String NEW_SOURCE = "NEW SOURCE";
  public static final String NEW_FILE = "NEW FILE";
  public static final String OPEN_FILE = "OPEN FILE";
  public static final String QUICK_NOTE = "QUICK NOTE";

  public static final String QUICK_UNDO = UNDO, QUICK_REDO = REDO, QUICK_INDENT = INDENT,
      QUICK_OUTDENT = OUTDENT, QUICK_COMMENT = COMMENT, QUICK_FIND = FIND, QUICK_WRAP = WRAP,
      QUICK_LANGUAGE = LANGUAGE, QUICK_SAVE = SAVE, QUICK_SAVE_AS = SAVE_AS,
      QUICK_NEW_DOCX = NEW_DOCX, QUICK_NEW_SOURCE = NEW_SOURCE, QUICK_NEW_FILE = NEW_FILE,
      QUICK_OPEN_FILE = OPEN_FILE, QUICK_QUICK_NOTE = QUICK_NOTE;

  /** Every command, in display order. */
  public static final String[] KEYS = {
      QUICK_UNDO, QUICK_REDO, QUICK_INDENT, QUICK_OUTDENT, QUICK_COMMENT, QUICK_FIND,
      QUICK_WRAP, QUICK_LANGUAGE, QUICK_SAVE, QUICK_NEW_DOCX, QUICK_NEW_SOURCE,
      QUICK_OPEN_FILE, QUICK_SAVE_AS, QUICK_QUICK_NOTE
  };

  private static final char[] LETTERS = {
      'Z', 'Y', 'I', 'E', 'U', 'F', 'T', 'L', 'S', 'R', 'N', 'O', 'A', 'Q'
  };

  /** The control letter of a command, or null when the command has no shortcut. */
  public static String controlKey(String command) {
    if (command == null) return null;
    for (int i = 0; i < KEYS.length; i++) {
      if (KEYS[i].equals(command)) return String.valueOf(LETTERS[i]);
    }
    return null;
  }

  /** The command code for a control letter, or null when that letter is not bound. */
  public static String commandForKey(int keyCode) {
    if (keyCode < KeyEvent.KEYCODE_A || keyCode > KeyEvent.KEYCODE_Z) return null;
    return commandForKey((char) ('A' + keyCode - KeyEvent.KEYCODE_A));
  }

  /** The command code for a letter, or null when that letter is not bound. */
  public static String commandForKey(char letter) {
    char upper = Character.toUpperCase(letter);
    for (int i = 0; i < KEYS.length; i++) {
      if (LETTERS[i] == upper) return KEYS[i];
    }
    return null;
  }

  /** The button label: the shortcut and the command name. */
  public static String label(String command) {
    return label(command,command);
  }

  /** Add the shortcut prefix to a button's own label text. */
  public static String label(String command, String text) {
    String key = controlKey(command);
    if(key==null || text.isEmpty())return text;
    String caption=text.equals(text.toUpperCase(java.util.Locale.ROOT))
        ? text.substring(0,1)+text.substring(1).toLowerCase(java.util.Locale.ROOT) : text;
    return caption+"("+key.toLowerCase(java.util.Locale.ROOT)+")";
  }

  /** Build one chip for a command. The caller decides the width and the action. */
  public static Button chip(Activity activity, String command, Runnable action) {
    NormalizedButton button = NormalizedButton.create(activity, label(command),
        UiConfig.STYLE_BUTTON_CHIP, action);
    return button;
  }

  /** Build one chip that runs the command itself. */
  public static Button commandChip(Activity activity, String command,
      Consumer<String> run) {
    return chip(activity, command, () -> run.accept(command));
  }

  /** Fill a horizontal row with one chip per command. */
  public static void addRow(Activity activity, LinearLayout parent, Consumer<String> action,
      String... commands) {
    LinearLayout row = new LinearLayout(activity);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, 1, 0, 1);
    for (String command : commands) {
      if (command == null || command.isEmpty()) {
        row.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
        continue;
      }
      row.addView(chip(activity, command, () -> action.accept(command)),
          new LinearLayout.LayoutParams(0, dp(activity, 32), 1f));
    }
    parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
  }

  public static void addRow(Activity activity, LinearLayout parent, Runnable action,
      String... commands) {
    addRow(activity, parent, command -> action.run(), commands);
  }

  private static int dp(Activity activity, int value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }

  /** Short reference of the keys, for module settings screens. */
  public static String reference() {
    return "Ctrl+Z Undo · Ctrl+Y Redo · Ctrl+I Indent · Ctrl+E Outdent · Ctrl+U Comment"
        + " · Ctrl+F Find · Ctrl+T Wrap · Ctrl+L Language · Ctrl+S Save"
        + " · Ctrl+R New docx · Ctrl+N New source · Ctrl+O Open file · Ctrl+Q Quick note";
  }
}
