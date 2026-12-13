package in.otrail;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Host-owned shortcut. File markers keep visibility in sync across the app and modules processes. */
final class NotesOverlay implements Application.ActivityLifecycleCallbacks {
  private static final String TAG = "otrail.quick.notes";
  private static final String POSITION = "notes-overlay";

  private static String scope(Activity a) {
    if (a instanceof ModuleActivity) return a.getIntent().getStringExtra("id");
    if (a instanceof MainActivity) return ((MainActivity) a).notesScope();
    if (a instanceof ModuleWorkspaceActivity) return ((ModuleWorkspaceActivity) a).notesScope();
    return a.getClass().getSimpleName();
  }

  private static File hidden(Activity a, String key) {
    return new File(a.getFilesDir(), "modules/notes-hidden/" + key);
  }

  /** True when the notes module is installed and its shortcut is not hidden for this screen. */
  static boolean available(Activity a) {
    String key = scope(a);
    File packages = new File(a.getFilesDir(), "modules/packages/mod13");
    File[] versions = packages.listFiles();
    boolean installed = false;
    if (versions != null) {
      for (File version : versions) {
        if (new File(version, "module.oTrail0").isFile()) {
          installed = true;
          break;
        }
      }
    }
    return installed && key != null && !hidden(a, key).exists();
  }

  /** Opens the quick note for this screen, like tapping the floating pencil. */
  static void open(Activity a) {
    openNote(a);
  }

  static void refresh(Activity a) {
    if (a.getParent() != null || a.isFinishing() || a.isDestroyed()) return;
    FrameLayout decor = (FrameLayout) a.getWindow().getDecorView();
    View existing = decor.findViewWithTag(TAG);
    // Modules show the pencil inside their single floating actions button.
    if (a instanceof ModuleActivity) {
      if (existing != null) decor.removeView(existing);
      return;
    }
    if (!available(a)) {
      if (existing != null) decor.removeView(existing);
      return;
    }
    if (existing != null) return;
    Button note = new Button(a);
    note.setTag(TAG);
    note.setTag(R.id.preserve_overlay_shape,Boolean.TRUE);
    note.setGravity(Gravity.CENTER);
    note.setIncludeFontPadding(false);
    note.setText("✎");
    note.setTextSize(18);
    note.setPadding(0, 0, 0, 0);
    note.setContentDescription("Quick note. Drag to move. Hold to configure visibility.");
    android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
    bg.setColor(0xeb102126);
    bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
    bg.setStroke(2, 0xff42e2da);
    note.setBackgroundTintList(null);
    note.setBackground(bg);
    note.setTextColor(0xff80fff4);
    note.setOnClickListener(v -> openNote(a));
    note.setOnLongClickListener(v -> {
      settings(a);
      return true;
    });
    int size = Math.round(35 * a.getResources().getDisplayMetrics().density);
    FrameLayout.LayoutParams params = position(a, decor, size);
    decor.addView(note, params);
    installDrag(a, decor, note, params, size);
  }

  private static FrameLayout.LayoutParams position(Activity a, FrameLayout decor, int size) {
    SharedPreferences prefs = a.getSharedPreferences(POSITION, Context.MODE_PRIVATE);
    float x = prefs.getFloat("x", 1f);
    float y = prefs.getFloat("y", .5f);
    int width = decor.getWidth();
    int height = decor.getHeight();
    if (width <= 0 || height <= 0) {
      DisplayMetrics metrics = a.getResources().getDisplayMetrics();
      width = metrics.widthPixels;
      height = metrics.heightPixels;
    }
    int availableWidth = Math.max(0, width - size);
    int availableHeight = Math.max(0, height - size);
    FrameLayout.LayoutParams params =
        new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.START);
    params.leftMargin = clamp(Math.round(x * availableWidth), 0, availableWidth);
    params.topMargin = clamp(Math.round(y * availableHeight), 0, availableHeight);
    return params;
  }

  private static void installDrag(
      Activity a, FrameLayout decor, Button note, FrameLayout.LayoutParams params, int size) {
    final float[] down = new float[2];
    final int[] start = new int[2];
    final boolean[] moved = {false};
    final boolean[] longPressed = {false};
    final int slop = ViewConfiguration.get(a).getScaledTouchSlop();
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable longPress = () -> {
      longPressed[0] = true;
      moved[0] = true;
      note.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
      settings(a);
    };
    note.setOnTouchListener((view, event) -> {
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          down[0] = event.getRawX();
          down[1] = event.getRawY();
          start[0] = params.leftMargin;
          start[1] = params.topMargin;
          moved[0] = false;
          longPressed[0] = false;
          view.setPressed(true);
          handler.postDelayed(longPress, 650);
          return true;
        case MotionEvent.ACTION_MOVE:
          float dx = event.getRawX() - down[0];
          float dy = event.getRawY() - down[1];
          if (!moved[0] && Math.hypot(dx, dy) > slop) {
            moved[0] = true;
            handler.removeCallbacks(longPress);
          }
          if (!moved[0]) return true;
          int availableWidth = Math.max(0, decor.getWidth() - size);
          int availableHeight = Math.max(0, decor.getHeight() - size);
          params.leftMargin = clamp(start[0] + Math.round(dx), 0, availableWidth);
          params.topMargin = clamp(start[1] + Math.round(dy), 0, availableHeight);
          view.setLayoutParams(params);
          return true;
        case MotionEvent.ACTION_UP:
          handler.removeCallbacks(longPress);
          view.setPressed(false);
          if (!moved[0] && !longPressed[0]) view.performClick();
          if (moved[0] && !longPressed[0]) savePosition(a, decor, params, size);
          return true;
        case MotionEvent.ACTION_CANCEL:
          handler.removeCallbacks(longPress);
          view.setPressed(false);
          return true;
        default:
          return true;
      }
    });
  }

  private static void savePosition(
      Activity a, FrameLayout decor, FrameLayout.LayoutParams params, int size) {
    int availableWidth = Math.max(1, decor.getWidth() - size);
    int availableHeight = Math.max(1, decor.getHeight() - size);
    a.getSharedPreferences(POSITION, Context.MODE_PRIVATE)
        .edit()
        .putFloat("x", clamp(params.leftMargin / (float) availableWidth, 0f, 1f))
        .putFloat("y", clamp(params.topMargin / (float) availableHeight, 0f, 1f))
        .apply();
  }

  private static int clamp(int value, int low, int high) {
    return Math.max(low, Math.min(high, value));
  }

  private static float clamp(float value, float low, float high) {
    return Math.max(low, Math.min(high, value));
  }

  /** Opens (or creates) one context note file and shows DOCS beside the current module. */
  private static void openNote(Activity a) {
    String scope = scope(a);
    if (scope == null || scope.isBlank()) scope = a.getClass().getSimpleName();
    String context = context(a, scope);
    File file = noteFile(a, scope, context);
    if (file == null) {
      Toast.makeText(a, "Could not create the notes file", Toast.LENGTH_LONG).show();
      return;
    }
    String noteFile = file.getAbsolutePath();
    if (a instanceof ModuleActivity) {
      String id = a.getIntent().getStringExtra("id");
      if (id != null && !id.isBlank() && !"mod13".equals(id)) {
        openWorkspace(a, id, noteFile, context);
        return;
      }
    } else if (a instanceof ModuleWorkspaceActivity) {
      String id = ((ModuleWorkspaceActivity) a).notesScope();
      if (id != null && !id.isBlank() && !"mod13".equals(id)) {
        openWorkspace(a, id, noteFile, context);
        return;
      }
    }
    a.startActivity(new Intent(a, ModuleActivity.class)
        .putExtra("id", "mod13")
        .putExtra("quickNote", true)
        .putExtra("noteFile", noteFile)
        .putExtra("noteContext", context));
  }

  private static void openWorkspace(
      Activity a, String moduleId, String noteFile, String noteContext) {
    ModuleStore store = new ModuleStore(a);
    String name = moduleId;
    try {
      for (SignedModuleCatalog.Release release : store.catalog(false)) {
        if (release.id().equals(moduleId)) {
          name = release.name();
          break;
        }
      }
    } catch (Exception ignored) {
      // A missing catalog still opens the notes beside the module.
    }
    a.startActivity(new Intent(a, ModuleWorkspaceActivity.class)
        .putExtra("ids", new String[] {moduleId, "mod13"})
        .putExtra("names", new String[] {name, "DOCS"})
        .putExtra("noteFile", noteFile)
        .putExtra("noteContext", noteContext)
        .putExtra("focus", 1));
  }

  private static File noteFile(Activity a, String scope, String context) {
    try {
      String safe = scope.replaceAll("[^A-Za-z0-9._-]", "-");
      if (safe.isBlank()) safe = "screen";
      File directory = new File(a.getFilesDir(), "modules/data/mod13/notes");
      if (!directory.isDirectory() && !directory.mkdirs()) return null;
      File file = new File(directory, "notes-" + safe + ".md");
      boolean fresh = !file.isFile() || file.length() == 0;
      try (Writer writer = new OutputStreamWriter(
          new FileOutputStream(file, true), StandardCharsets.UTF_8)) {
        if (!fresh) writer.write("\n\n---\n\n");
        writer.write(context);
        writer.write("\n\n");
      }
      return file;
    } catch (IOException error) {
      ModuleLog.event("host", "notes.file", error.toString());
      return null;
    }
  }

  private static String context(Activity a, String scope) {
    String name = scope;
    String version = "";
    try {
      ModuleStore store = new ModuleStore(a);
      version = store.active(scope);
      for (SignedModuleCatalog.Release release : store.catalog(false)) {
        if (release.id().equals(scope)) {
          name = release.name();
          if (version.isBlank()) version = release.version();
          break;
        }
      }
    } catch (Exception ignored) {
      // Context is best-effort; the note still opens.
    }
    Configuration config = a.getResources().getConfiguration();
    DisplayMetrics metrics = a.getResources().getDisplayMetrics();
    String orientation =
        config.orientation == Configuration.ORIENTATION_LANDSCAPE ? "landscape" : "portrait";
    return "# Quick note · " + name + " (" + scope + (version.isBlank() ? "" : " " + version) + ")\n"
        + "- Activity: " + a.getClass().getSimpleName() + "\n"
        + "- UI: " + config.screenWidthDp + "×" + config.screenHeightDp + "dp · "
        + orientation + " · density " + metrics.density + " · text scale " + config.fontScale + "\n"
        + "- Opened: " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
  }

  static void settings(Activity a) {
    LinkedHashMap<String, String> options = new LinkedHashMap<>();
    options.put("map", "Map");
    options.put("downloads", "Map downloads");
    options.put("ModuleManagerActivity", "Extension modules");
    options.put("RemoteDesktopActivity", "Remote desktop");
    try {
      ModuleStore store = new ModuleStore(a);
      for (SignedModuleCatalog.Release r : store.catalog(false)) {
        if (store.installed(r)) options.putIfAbsent(r.id(), r.name());
      }
    } catch (Exception e) {
      ModuleLog.event("host", "notes.settings", e.toString());
    }
    String[] keys = options.keySet().toArray(new String[0]);
    boolean[] visible = new boolean[keys.length];
    for (int i = 0; i < keys.length; i++) visible[i] = !hidden(a, keys[i]).exists();
    new AlertDialog.Builder(a)
        .setTitle("Show floating notes icon")
        .setMultiChoiceItems(options.values().toArray(new String[0]), visible, (d, i, on) -> {
          File f = hidden(a, keys[i]);
          try {
            if (on) {
              if (f.exists() && !f.delete()) throw new IOException("Cannot restore shortcut");
            } else {
              f.getParentFile().mkdirs();
              f.createNewFile();
            }
            refresh(a);
          } catch (IOException e) {
            Toast.makeText(a, e.getMessage(), Toast.LENGTH_SHORT).show();
          }
        })
        .setPositiveButton("Done", null)
        .show();
  }

  public void onActivityResumed(Activity a) { refresh(a); }
  public void onActivityCreated(Activity a, Bundle state) { ModuleAppearance.attachHost(a); }
  public void onActivityStarted(Activity a) {}
  public void onActivityPaused(Activity a) {}
  public void onActivityStopped(Activity a) {}
  public void onActivityDestroyed(Activity a) {}
  public void onActivitySaveInstanceState(Activity a, Bundle state) {}
}
