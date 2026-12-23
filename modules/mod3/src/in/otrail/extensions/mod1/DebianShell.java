package in.otrail.extensions.mod1;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import in.otrail.UiConfig;
import in.otrail.modules.KeyboardV1;
import in.otrail.modules.ModuleV1;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Shell management interface. The Debian image belongs to GOD (mod1); this
 * module owns the map launcher and keeps several live PTY sessions.
 */
public final class DebianShell implements ModuleV1 {
  private static final int KEY_NORMAL = 0;
  private static final int KEY_MOD = 1;
  private static final int KEY_ACTION = 2;
  private static final int KEY_ACTIVE = 3;
  private static final int KEYBOARD_ROW_HEIGHT_DP = 31;
  private static final String[] SPECIAL_DEFAULTS = {"-", "=", "[", "]", ";", "/", "{", "}", "*"};

  private Activity activity;
  private Host host;
  private LinearLayout root;
  private LinearLayout tabsRow;
  private LinearLayout actionMenu;
  private Button menuToggle;
  private LinearLayout keyboardRows;
  private View moduleKeyboard;
  private TextView status;
  private android.webkit.WebView terminal;
  private boolean pageReady;
  private final List<String> waitingScripts = new ArrayList<>();
  private final Set<Integer> hydrated = new HashSet<>();
  private android.content.SharedPreferences prefs;
  private View tools, keypad;
  private TextView debugText;
  private WordPredictor predictor;
  private LinearLayout suggestionRow;
  private HorizontalScrollView suggestionScroll;
  private Runnable repeatTask;
  private final Handler keyHandler = new Handler(Looper.getMainLooper());


  private final List<Session> sessions = new ArrayList<>();
  /** One command history shared by every tab so a command typed in one is recallable in all. */
  private final List<String> history = new ArrayList<>();
  private Session active;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newCachedThreadPool();
  private final ExecutorService inputQueue = Executors.newSingleThreadExecutor();

  private boolean caps;
  private boolean symbols;
  private boolean ctrl;
  private final int[] specialUsage = new int[128];
  private final String[] specials = SPECIAL_DEFAULTS.clone();
  private int specialTyped;
  private boolean closed;
  private boolean setupRequested;
  private boolean terminalInput;

  private int nextTab;
  private int pickerTab;
  private static final int INSERT_PATH=19051, TERMINAL_HERE=19052;
  private static final String ANDROID_LABEL="Android · app permissions";


  @Override public String id() {
    return "mod3";
  }

  @Override public View create(Activity activity, Host host) throws Exception {
    if (root != null) detach();
    this.activity = activity;
    this.host = host;
    this.closed = false;
    // The shell and its project browser share the wide layout. The user can
    // return to portrait through Android rotation settings without losing tabs.
    activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
    predictor = new WordPredictor(host.privateDirectory());
    try {
      activity.getWindow().setSoftInputMode(
          WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
              | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    } catch (Exception ignored) {
      // A few OEM windows reject soft-input hints.
    }

    root = new KeyRoot(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(UiConfig.MODULE_BACKGROUND);
    root.setPadding(dp(8), dp(6), dp(8), dp(6));
    root.setFocusableInTouchMode(true);

    status = label("Preparing shared Debian image…", UiConfig.MODULE_LABEL_SIZE_SP, UiConfig.MODULE_MUTED);
    status.setMaxLines(2);
    status.setEllipsize(TextUtils.TruncateAt.END);
    root.addView(status);
    root.addView(tabsBar(), new LinearLayout.LayoutParams(-1, dp(32)));
    actionMenu = (LinearLayout) actionMenuPanel();
    actionMenu.setVisibility(View.GONE);
    root.addView(actionMenu, new LinearLayout.LayoutParams(-1, -2));
    root.addView(terminalPanel(), new LinearLayout.LayoutParams(-1, 0, 1));
    tools = clipboardRow();
    tools.setVisibility(prefs.getBoolean("tools", true) ? View.VISIBLE : View.GONE);
    root.addView(tools, new LinearLayout.LayoutParams(-1, -2));


    keypad = keyboardPanel();
    root.addView(keypad);
    keypad.setVisibility(prefs.getBoolean("keypad", true) ? View.VISIBLE : View.GONE);
    debugText = label("ready", 9, UiConfig.MODULE_MUTED);
    debugText.setSingleLine(true);
    debugText.setEllipsize(TextUtils.TruncateAt.START);
    root.addView(debugText);

    restoreHistory();
    int restoredActive = restoreState();
    buildTabs();
    if (active == null) {
      int configured = (prefs == null) ? 0 : prefs.getInt("mainShell", 0);
      Session initial = null;
      if (configured > 0) {
        for (Session session : sessions)
          if (session.number == configured) initial = session;
      }
      if (initial == null && restoredActive > 0) {
        for (Session session : sessions)
          if (session.number == restoredActive) initial = session;
      }
      if (initial == null && !sessions.isEmpty()) {
        Session latest = sessions.get(0);
        for (Session session : sessions)
          if (session.number > latest.number) latest = session;
        initial = latest;
      }
      if (initial != null) switchSession(initial);
    }
    root.requestFocus();
    host.keepProcessAlive(true);
    for(Session restored:sessions)
      if(restored.android && restored.process==null && !restored.exited)launch(restored);
    if(host.moduleVersion("mod1").isEmpty())show("Choose + TAB for Android Device Shell; Debian requires GOD");
    else setup(false);
    String cwd=activity.getIntent().getStringExtra("deviceCwd");
    if(cwd!=null){activity.getIntent().removeExtra("deviceCwd");addBackend(true,new File(cwd));}
    else if(activity.getIntent().getBooleanExtra("deviceTab",false)){
      activity.getIntent().removeExtra("deviceTab");addBackend(true,null);
    }
    handler.post(poll);
    return root;
  }

  private View header() {
    LinearLayout bar = row();
    bar.setBackgroundColor(UiConfig.MODULE_HEADER_BACKGROUND);
    bar.setPadding(dp(6), 0, dp(4), 0);

    TextView dot = label("●", 12, UiConfig.MODULE_DOT_ONLINE);
    dot.setPadding(dp(2), 0, dp(5), 0);
    bar.addView(dot);

    TextView title = label("Debian shell manager", UiConfig.MODULE_HEADER_SIZE_SP, UiConfig.MODULE_TEXT);
    title.setTypeface(Typeface.create(UiConfig.STATUS_FONT, Typeface.BOLD));
    bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    bar.addView(chip("REPAIR", this::repair),
        new LinearLayout.LayoutParams(-2, dp(UiConfig.MODULE_KEY_HEIGHT_DP)));
    bar.addView(chip("HALT", this::exitAll),
        new LinearLayout.LayoutParams(-2, dp(UiConfig.MODULE_KEY_HEIGHT_DP)));
    Button text = chip("TEXT", this::appearance);
    text.setContentDescription("Configure terminal font and colors");
    bar.addView(text, new LinearLayout.LayoutParams(-2, dp(UiConfig.MODULE_KEY_HEIGHT_DP)));
    Button main = chip("MAIN", () -> {
      if (active == null) return;
      if (prefs != null) prefs.edit().putInt("mainShell", active.number).apply();
      status.setText("Main shell set to " + active.number);
    });
    main.setContentDescription("Set the current shell as the main shell used by the base app toggle");
    bar.addView(main, new LinearLayout.LayoutParams(-2, dp(UiConfig.MODULE_KEY_HEIGHT_DP)));

    LinearLayout.LayoutParams params =
        new LinearLayout.LayoutParams(-1, dp(UiConfig.MODULE_HEADER_HEIGHT_DP));
    params.setMargins(0, 0, 0, dp(2));
    bar.setLayoutParams(params);
    return bar;
  }

  private View tabsBar() {
    HorizontalScrollView scroll = new HorizontalScrollView(activity);
    scroll.setHorizontalScrollBarEnabled(false);
    tabsRow = new LinearLayout(activity);
    tabsRow.setOrientation(LinearLayout.HORIZONTAL);
    tabsRow.setGravity(Gravity.CENTER_VERTICAL);
    scroll.addView(tabsRow, new HorizontalScrollView.LayoutParams(-2, -1));

    LinearLayout bar = new LinearLayout(activity);
    bar.setOrientation(LinearLayout.HORIZONTAL);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
    menuToggle = chip("\u22EF", this::toggleActionMenu);
    menuToggle.setContentDescription("Open consolidated actions menu");
    bar.addView(menuToggle, new LinearLayout.LayoutParams(-2, -1));
    return bar;
  }

  private View actionMenuPanel() {
    LinearLayout panel = new LinearLayout(activity);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(dp(2), dp(2), dp(2), dp(2));
    GradientDrawable background = new GradientDrawable();
    background.setColor(UiConfig.MODULE_SURFACE);
    background.setCornerRadius(dp(8));
    background.setStroke(dp(1), UiConfig.MODULE_DIVIDER);
    panel.setBackground(background);

    addMenuButton(panel, "REPAIR", this::repair);
    addMenuButton(panel, "HALT", this::exitAll);
    Button text = addMenuButton(panel, "TEXT", this::appearance);
    text.setContentDescription("Configure terminal font and colors");
    Button main = addMenuButton(panel, "MAIN", () -> {
      if (active == null) return;
      if (prefs != null) prefs.edit().putInt("mainShell", active.number).apply();
      status.setText("Main shell set to " + active.number);
    });
    main.setContentDescription("Set the current shell as the main shell used by the base app toggle");

    String[][] items = {
        {"Files", "files"},
        {"Project tree", "project"},
        {"Capsule", "capsule"},
        {"</> GOD", "god"},
        {">_ START", "start"},
        {"\u2699 STORAGE", "storage"},
        {"\u21BB REINSTALL", "repair"}
    };
    for (String[] item : items) {
      Button button = addMenuButton(panel, item[0], () -> runNav(item[1]));
      button.setTextSize(8);
    }
    return panel;
  }

  private Button addMenuButton(LinearLayout panel, String text, Runnable action) {
    Button button = chip(text, action);
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.setMargins(0, dp(1), 0, dp(1));
    panel.addView(button, params);
    return button;
  }

  private void toggleActionMenu() {
    if (actionMenu == null) return;
    boolean show = actionMenu.getVisibility() != View.VISIBLE;
    actionMenu.setVisibility(show ? View.VISIBLE : View.GONE);
    if (menuToggle != null) menuToggle.setText(show ? "\u00D7" : "\u22EF");
  }

  private View terminalPanel() {
    prefs = activity.getSharedPreferences("debian-terminal", Context.MODE_PRIVATE);
    loadSpecials();
    terminal = new android.webkit.WebView(activity) {
      @Override public android.view.inputmethod.InputConnection onCreateInputConnection(EditorInfo info) {
        android.view.inputmethod.InputConnection connection = super.onCreateInputConnection(info);
        info.imeOptions |= EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN;
        return connection;
      }
    };
    terminal.setBackgroundColor(UiConfig.TERMINAL_BACKGROUND);
    android.webkit.WebSettings settings = terminal.getSettings();
    settings.setJavaScriptEnabled(true);
    settings.setAllowFileAccess(false);
    settings.setAllowContentAccess(false);
    settings.setBlockNetworkLoads(true);
    terminal.setWebViewClient(new android.webkit.WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view,
          android.webkit.WebResourceRequest request) { return true; }
      @Override public void onPageFinished(android.webkit.WebView view, String url) {
        if (closed) return;
        pageReady = true;
        waitingScripts.clear();
        hydrated.clear();
        applyAppearance();
        buildTabs();
        if (active != null) {
          js("select(" + active.number + ")");
          replay(active);
        }
      }
    });
    terminal.setOnFocusChangeListener((view, focused) -> {
      if (!focused) return;
      terminalInput = true;
      hideSoftKeyboard();
    });
    terminal.addOnLayoutChangeListener((view, left, top, right, bottom,
        oldLeft, oldTop, oldRight, oldBottom) -> {
      if (bottom - top != oldBottom - oldTop) refit();
    });
    terminal.addJavascriptInterface(new Bridge(), "Shell");
    try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(host.packageFile());
         InputStream stream = zip.getInputStream(zip.getEntry("terminal.html"))) {
      java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int count;
      while ((count = stream.read(buffer)) != -1) bytes.write(buffer, 0, count);
      terminal.loadData(android.util.Base64.encodeToString(bytes.toByteArray(),
          android.util.Base64.NO_WRAP), "text/html", "base64");
    } catch (Exception failure) {
      logHost("error", "terminal · " + failure);
      throw new IllegalStateException("Unable to load packaged terminal", failure);
    }
    return terminal;
  }

  private void js(String script) {
    if (closed || terminal == null) return;
    if (pageReady) terminal.evaluateJavascript(script, null);
    else waitingScripts.add(script);
  }

  /** The shell keypad is the only touch input; never let Android cover the grid. */
  private void hideSoftKeyboard() {
    Activity owner = activity;
    if (owner == null || terminal == null) return;
    try {
      InputMethodManager manager =
          (InputMethodManager) owner.getSystemService(Context.INPUT_METHOD_SERVICE);
      if (manager != null) manager.hideSoftInputFromWindow(terminal.getWindowToken(), 0);
    } catch (Exception ignored) {
      // Some OEM services refuse to hide an unrelated window token.
    }
  }

  /** Recompute the terminal grid for the space left above the keypad. */
  private void refit() {
    handler.postDelayed(() -> js("refit()"), 90);
  }

  public final class Bridge {
    @android.webkit.JavascriptInterface public void focused(int id) {
      ui(() -> {
        if (active != null && active.number == id) terminalInput = true;
      });
    }
    @android.webkit.JavascriptInterface public void input(int id, String data) {
      ui(() -> {
        for (Session session : sessions) {
          if (session.number != id) continue;
          if ("\r".equals(data)) { recordCommand(session); session.cursor = 0; }
          else if ("\u007f".equals(data) && session.cursor > 0) {
            session.line.deleteCharAt(session.cursor - 1);
            session.cursor--;
          } else if ("\u001b[D".equals(data)) session.cursor = Math.max(0, session.cursor - 1);
          else if ("\u001b[C".equals(data)) session.cursor = Math.min(session.line.length(), session.cursor + 1);
          else if ("\u001b[H".equals(data) || "\u001b[1~".equals(data)) session.cursor = 0;
          else if ("\u001b[F".equals(data) || "\u001b[4~".equals(data)) session.cursor = session.line.length();
          else if (!data.isEmpty() && data.charAt(0) >= ' ') {
            if (session.cursor == session.line.length()) session.line.append(data);
            else session.line.insert(session.cursor, data);
            session.cursor += data.length();
          }
          send(session, data);
          updateSuggestions();
          break;
        }
      });
    }
    /** Copy from the in-page selection bar straight into the Android clipboard. */
    @android.webkit.JavascriptInterface public boolean clipboard(String text) {
      return copyToClipboard(text);
    }
    @android.webkit.JavascriptInterface public void size(int id, int cols, int rows) {
      ui(() -> {
        if (active == null || active.number != id) return;
        active.cols = Math.max(2, Math.min(1000, cols));
        active.rows = Math.max(1, Math.min(1000, rows));
        resize(active);
      });
    }
  }

  private void resize(Session session) {
    if (closed || !session.running) return;
    final int cols = session.cols, rows = session.rows;
    io.execute(() -> {
      synchronized (session.resizeLock) {
        if (!session.running || !session.ttyFile.isFile()) return;
        if (session.lastCols == cols && session.lastRows == rows) return;
        try {
          String path = new String(java.nio.file.Files.readAllBytes(session.ttyFile.toPath()),
              StandardCharsets.US_ASCII).trim();
          if (!path.matches("/dev/pts/[0-9]+")) return;
          Process resize = new ProcessBuilder("/system/bin/stty", "-F", path,
              "rows", Integer.toString(rows), "cols", Integer.toString(cols)).start();
          if (!resize.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
            resize.destroyForcibly();
            if (session.running) debug("Resize timeout · " + path);
            return;
          }
          if (resize.exitValue() == 0) {
            session.lastCols = cols;
            session.lastRows = rows;
          } else if (session.running) {
            debug("Resize failed · " + path);
          }
        } catch (Exception failure) {
          if (session.running) debug("Resize · " + failure.getMessage());
        }
      }
    });
  }

  /** Colour slots exposed by the TEXT menu; the key is the xterm theme field. */
  private static final String[][] COLOR_SLOTS = {
      {"Background", "background"},
      {"Primary text", "foreground"},
      {"Secondary text", "brightBlack"},
      {"Cursor", "cursor"},
      {"Selection", "selectionBackground"},
      {"ANSI black", "black"},
      {"ANSI red", "red"},
      {"ANSI green", "green"},
      {"ANSI yellow", "yellow"},
      {"ANSI blue", "blue"},
      {"ANSI magenta", "magenta"},
      {"ANSI cyan", "cyan"},
      {"ANSI white", "white"},
      {"ANSI bright red", "brightRed"},
      {"ANSI bright green", "brightGreen"},
      {"ANSI bright yellow", "brightYellow"},
      {"ANSI bright blue", "brightBlue"},
      {"ANSI bright magenta", "brightMagenta"},
      {"ANSI bright cyan", "brightCyan"},
      {"ANSI bright white", "brightWhite"}
  };

  /** Default palette per preset theme, in {@link #COLOR_SLOTS} order. */
  private static final String[][] THEME_COLORS = {
      {"#080b11", "#d7f5f7", "#a3b4c4", "#54e5d8", "#264f78", "#7c8ea1", "#ff6b6b",
       "#7ee787", "#f2cc60", "#79b8ff", "#d2a8ff", "#56d4dd", "#d7f5f7", "#ff9d9d",
       "#a8e6a3", "#ffe08a", "#a5d6ff", "#e2c4ff", "#8ee6ee", "#ffffff"},
      {"#000000", "#e6e6e6", "#a8a8a8", "#b2ff59", "#2f4f6f", "#808080", "#ff5555",
       "#50fa7b", "#f1fa8c", "#8be9fd", "#ff79c6", "#8be9fd", "#f8f8f2", "#ff7a7a",
       "#7dffb0", "#ffffa4", "#a6f0ff", "#ffa8dd", "#a6f0ff", "#ffffff"},
      {"#101010", "#ffffff", "#c0c0c0", "#ffff00", "#555555", "#8a8a8a", "#ff7b72",
       "#7ee787", "#f2cc60", "#79c0ff", "#d2a8ff", "#56d4dd", "#ffffff", "#ffa198",
       "#aff5b4", "#f8e3a1", "#a5d6ff", "#e2c4ff", "#8ee6ee", "#ffffff"}
  };

  private interface ColorTarget {
    void apply(int color);
  }

  private void applyAppearance() {
    int theme = prefs.getInt("theme", 0);
    JSONObject palette = themePalette(theme);
    JSONObject custom = customPalette();
    java.util.Iterator<String> keys = custom.keys();
    while (keys.hasNext()) {
      String key = keys.next();
      try {
        palette.put(key, custom.optString(key, palette.optString(key, "#ffffff")));
      } catch (Exception ignored) {
        // A malformed custom entry keeps the preset colour.
      }
    }
    js("configure(" + prefs.getInt("size", 13) + ","
        + JSONObject.quote(prefs.getBoolean("jetbrains", false) ? "JetBrains, monospace" : "monospace")
        + "," + theme + "," + JSONObject.quote(palette.toString())
        // Custom colours are applied verbatim; presets keep the readable contrast floor.
        + "," + (custom.length() > 0 ? "1" : "4.5") + ")");
  }

  private JSONObject themePalette(int theme) {
    int index = Math.max(0, Math.min(THEME_COLORS.length - 1, theme));
    JSONObject palette = new JSONObject();
    for (int slot = 0; slot < COLOR_SLOTS.length; slot++) {
      try {
        palette.put(COLOR_SLOTS[slot][1], THEME_COLORS[index][slot]);
      } catch (Exception ignored) {
        // Every slot has a valid key.
      }
    }
    return palette;
  }

  private JSONObject customPalette() {
    if (prefs == null) return new JSONObject();
    try {
      return new JSONObject(prefs.getString("palette", "{}"));
    } catch (Exception ignored) {
      return new JSONObject();
    }
  }

  private void appearance() {
    String[] themes = {"oTrail Dark", "AMOLED", "High contrast"};
    int theme = Math.max(0, Math.min(themes.length - 1, prefs.getInt("theme", 0)));
    boolean custom = customPalette().length() > 0;
    String[] items = {
        "Theme · " + themes[theme],
        "Colours · " + (custom ? "customised" : "theme defaults"),
        "Font · " + (prefs.getBoolean("jetbrains", false) ? "JetBrains Mono" : "System Mono"),
        "Size · " + prefs.getInt("size", 13),
        "Haptic feedback · " + (prefs.getBoolean("haptic", false) ? "On" : "Off"),
        "Clipboard controls · " + (prefs.getBoolean("tools", true) ? "Shown" : "Hidden"),
        "Reset custom colours",
        "Shell keyboard · " + (prefs.getBoolean("keypad", true) ? "Shown" : "Hidden")};
    new AlertDialog.Builder(activity).setTitle("Shell text · font and colours").setItems(items,(d,i) -> {
      if (i == 0) new AlertDialog.Builder(activity).setItems(themes,(dialog,n) -> {
        prefs.edit().putInt("theme",n).apply(); applyAppearance();
      }).show();
      if (i == 1) chooseColor();
      if (i == 2) {
        prefs.edit().putBoolean("jetbrains",!prefs.getBoolean("jetbrains",false)).apply(); applyAppearance();
      }
      if (i == 3) {
        String[] sizes = new String[15];
        for (int n=0;n<sizes.length;n++) sizes[n] = Integer.toString(10+n);
        new AlertDialog.Builder(activity).setTitle("Font size").setItems(sizes,(dialog,n) -> {
          prefs.edit().putInt("size",10+n).apply(); applyAppearance();
        }).show();
      }
      if (i == 4) {
        prefs.edit().putBoolean("haptic", !prefs.getBoolean("haptic", false)).apply();
        show("Haptic feedback " + (prefs.getBoolean("haptic", false) ? "on" : "off"));
      }
      if (i == 5) {
        if (tools == null) return;
        boolean visible = tools.getVisibility() != View.VISIBLE;
        prefs.edit().putBoolean("tools",visible).apply();
        tools.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (tools.getLayoutParams() != null) {
          tools.getLayoutParams().height = visible ? -2 : 0;
          tools.requestLayout();
        }
        if (root != null) { root.requestLayout(); root.invalidate(); }
        refit();
      }
      if (i == 6) {
        prefs.edit().remove("palette").apply();
        applyAppearance();
        show("Colours reset to " + themes[theme]);
      }
      if (i == 7) {
        if (keypad == null) return;
        boolean visible = keypad.getVisibility() != View.VISIBLE;
        prefs.edit().putBoolean("keypad",visible).apply();
        keypad.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (keypad.getLayoutParams() != null) {
          keypad.getLayoutParams().height = visible ? -2 : 0;
          keypad.requestLayout();
        }
        if (root != null) { root.requestLayout(); root.invalidate(); }
        if (terminal != null) terminal.requestLayout();
        handler.postDelayed(this::refit, 60);
        handler.postDelayed(this::refit, 180);
        handler.postDelayed(this::refit, 400);
        show("Shell keyboard " + (visible ? "shown" : "hidden"));
      }
    }).show();
  }

  /** Pick one of the background/text/ANSI slots, then choose its colour. */
  private void chooseColor() {
    JSONObject custom = customPalette();
    JSONObject base = themePalette(prefs.getInt("theme", 0));
    String[] lines = new String[COLOR_SLOTS.length];
    for (int slot = 0; slot < COLOR_SLOTS.length; slot++) {
      String key = COLOR_SLOTS[slot][1];
      lines[slot] = COLOR_SLOTS[slot][0] + " · "
          + custom.optString(key, base.optString(key, "#ffffff")).toUpperCase(Locale.US);
    }
    new AlertDialog.Builder(activity)
        .setTitle("Terminal colours")
        .setItems(lines, (dialog, which) -> {
          String key = COLOR_SLOTS[which][1];
          int current = parseColor(custom.optString(key, base.optString(key, "#ffffff")));
          pickColor(COLOR_SLOTS[which][0], current, color -> {
            JSONObject next = customPalette();
            try {
              next.put(key, hex(color));
            } catch (Exception ignored) {
              return;
            }
            prefs.edit().putString("palette", next.toString()).apply();
            applyAppearance();
            show(COLOR_SLOTS[which][0] + " · " + hex(color));
          });
        })
        .setNeutralButton("Reset all", (dialog, which) -> {
          prefs.edit().remove("palette").apply();
          applyAppearance();
        })
        .setNegativeButton("Close", null)
        .show();
  }

  /** Compact full-spectrum HSV picker in a dialog. */
  private void pickColor(String title, int current, ColorTarget target) {
    Activity owner = activity;
    if (owner == null) return;
    LinearLayout box = new LinearLayout(owner);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(16), dp(8), dp(16), dp(2));

    ColorPickerView picker = new ColorPickerView(owner);
    picker.setColor(current);
    box.addView(picker, new LinearLayout.LayoutParams(-1, dp(190)));

    TextView preview = label("", 12, UiConfig.MODULE_TEXT);
    preview.setSingleLine(true);
    preview.setGravity(Gravity.CENTER);
    box.addView(preview, new LinearLayout.LayoutParams(-1, -2));

    final int[] chosen = {current};
    preview.setText(hex(current).toUpperCase(Locale.US));
    picker.setListener(color -> {
      chosen[0] = color;
      preview.setText(hex(color).toUpperCase(Locale.US));
    });

    new AlertDialog.Builder(owner)
        .setTitle(title)
        .setView(box)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Apply", (dialog, which) -> target.apply(chosen[0]))
        .show();
  }

  private static String hex(int color) {
    return String.format(Locale.US, "#%06x", color & 0xffffff);
  }

  private static int parseColor(String value) {
    try {
      return android.graphics.Color.parseColor(value);
    } catch (Exception ignored) {
      return 0xffffffff;
    }
  }

  private View clipboardRow() {
    LinearLayout row = row();
    row.setPadding(dp(2), 0, dp(2), 0);
    row.addView(chip("COPY", this::copyTerminal), new LinearLayout.LayoutParams(0, -1, 1));
    row.addView(chip("PASTE", this::pasteTerminal), new LinearLayout.LayoutParams(0, -1, 1));
    row.addView(chip("SEL ALL", this::selectAll), new LinearLayout.LayoutParams(0, -1, 1));
    row.addView(chip("HIST", this::showHistory), new LinearLayout.LayoutParams(0, -1, 1));
    return row;
  }

  /** Keys are deliberately short, but tall enough for reliable touch input. */
  private View keyboardPanel() throws Exception {
    LinearLayout panel = new LinearLayout(activity);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(dp(3), dp(2), dp(3), dp(2));

    GradientDrawable background = new GradientDrawable();
    background.setColor(UiConfig.MODULE_SURFACE);
    background.setCornerRadius(dp(10));
    background.setStroke(dp(1), UiConfig.MODULE_DIVIDER);
    panel.setBackground(background);

    suggestionScroll = new HorizontalScrollView(activity);
    suggestionScroll.setHorizontalScrollBarEnabled(false);
    suggestionScroll.setFillViewport(false);
    suggestionRow = new LinearLayout(activity);
    suggestionRow.setOrientation(LinearLayout.HORIZONTAL);
    suggestionRow.setPadding(dp(2), dp(1), dp(2), dp(1));
    suggestionScroll.addView(suggestionRow, new HorizontalScrollView.LayoutParams(-2, -2));
    suggestionScroll.setVisibility(View.GONE);
    panel.addView(suggestionScroll, new LinearLayout.LayoutParams(-1, dp(24)));
    panel.addView(clipboardRow(), new LinearLayout.LayoutParams(-1, dp(UiConfig.MODULE_KEY_HEIGHT_DP)));

    // Debian Shell depends on the KB module; its keypad is the app-wide keyboard.
    moduleKeyboard = host.keyboard(activity, new ShellKeyboardTarget());
    panel.addView(moduleKeyboard, new LinearLayout.LayoutParams(-1, -2));
    return panel;
  }

  private void buildKeyboard() {
    if (keyboardRows == null) return;
    keyboardRows.removeAllViews();
    addUtilityRow();
    if (symbols) {
      addTextRow("~!@#$%^&*()");
      addTextRow("-_=+[]{}\\|");
      addTextRow(";:'\"<>/?,.");
      addTextRow("`€£§°±×÷©®");
      addBottomRow(true);
    } else {
      addTextRow("1234567890");
      addLetterRow("qwertyuiop");
      addLetterRow("asdfghjkl");
      addShiftRow();
      addSpecialRow();
      addBottomRow(false);
    }
  }

  private void addUtilityRow() {
    LinearLayout row = newRow();
    addKey(row, "ESC", 1, KEY_MOD, () -> sendKey("\u001b"));
    addKey(row, "TAB", 1, KEY_MOD, () -> sendKey("\t"));
    addKey(row, "^C", 1, KEY_MOD, () -> sendKey("\u0003"));
    addKey(row, "^D", 1, KEY_MOD, () -> sendKey("\u0004"));
    addKey(row, "^L", 1, KEY_MOD, () -> sendKey("\u000c"));
    addKey(row, "←", 1, KEY_MOD, () -> sendKey("\u001b[D"));
    addKey(row, "↑", 1, KEY_MOD, () -> sendKey("\u001b[A"));
    addKey(row, "↓", 1, KEY_MOD, () -> sendKey("\u001b[B"));
    addKey(row, "→", 1, KEY_MOD, () -> sendKey("\u001b[C"));
    addKeyboardRow(row);
  }

  private void addTextRow(String text) {
    LinearLayout row = newRow();
    for (char value : text.toCharArray()) {
      String keyText = String.valueOf(value);
      addKey(row, keyText, 1, KEY_NORMAL, () -> typeText(keyText));
    }
    addKeyboardRow(row);
  }

  private void addLetterRow(String letters) {
    LinearLayout row = newRow();
    for (char value : letters.toCharArray()) {
      String keyText = caps ? String.valueOf(Character.toUpperCase(value)) : String.valueOf(value);
      addKey(row, keyText, 1, KEY_NORMAL, () -> typeLetter(value));
    }
    addKeyboardRow(row);
  }

  private void addShiftRow() {
    LinearLayout row = newRow();
    addKey(row, "CAPS", 1.5f, caps ? KEY_ACTIVE : KEY_MOD, () -> {
      caps = !caps;
      rebuildKeyboard();
    });
    for (char value : "zxcvbnm".toCharArray()) {
      String keyText = caps ? String.valueOf(Character.toUpperCase(value)) : String.valueOf(value);
      addKey(row, keyText, 1, KEY_NORMAL, () -> typeLetter(value));
    }
    addKey(row, ",", 1, KEY_NORMAL, () -> typeText(","));
    addKey(row, ".", 1, KEY_NORMAL, () -> typeText("."));
    addKey(row, "?", 1, KEY_NORMAL, () -> typeText("?"));
    addKeyboardRow(row);
  }

  private void addSpecialRow() {
    LinearLayout row = newRow();
    for (final String special : specials) {
      addKey(row, special, 1, KEY_NORMAL, () -> typeText(special));
    }
    addKeyboardRow(row);
  }

  private void addBottomRow(boolean symbolsLayer) {
    LinearLayout row = newRow();
    addKey(row, symbolsLayer ? "ABC" : "?123", 1, KEY_MOD, () -> {
      symbols = !symbols;
      ctrl = false;
      rebuildKeyboard();
    });
    addKey(row, "CTRL", 1, ctrl ? KEY_ACTIVE : KEY_MOD, () -> {
      ctrl = !ctrl;
      rebuildKeyboard();
    });
    if (!symbolsLayer) addKey(row, "'", 1, KEY_NORMAL, () -> typeText("'"));
    addKey(row, "SPACE", 3, KEY_MOD, () -> typeText(" "));
    addKey(row, "⌫", 1, KEY_MOD, this::backspace);
    addKey(row, "ENTER", 2, KEY_ACTION, this::enter);
    addKeyboardRow(row);
  }

  private LinearLayout newRow() {
    LinearLayout row = new LinearLayout(activity);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    return row;
  }

  private void addKeyboardRow(LinearLayout row) {
    keyboardRows.addView(row, new LinearLayout.LayoutParams(-1, dp(KEYBOARD_ROW_HEIGHT_DP)));
  }

  private void addKey(LinearLayout row, String text, float weight, int kind, Runnable action) {
    Button key = new Button(activity);
    key.setText(text);
    key.setAllCaps(false);
    key.setSingleLine(true);
    key.setGravity(Gravity.CENTER);
    key.setTextSize(11);
    key.setTextColor(kind == KEY_MOD ? UiConfig.MODULE_TEXT : 0xff000000);
    key.setTypeface(Typeface.create(UiConfig.BODY_FONT, Typeface.BOLD));
    key.setIncludeFontPadding(false);
    key.setStateListAnimator(null);
    key.setMinHeight(0);
    key.setMinimumHeight(0);
    key.setMinWidth(0);
    key.setMinimumWidth(0);
    key.setPadding(0, 0, 0, 0);
    key.setBackgroundTintList(null);

    int fill = keyColor(kind);
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(fill);
    frame.setCornerRadius(dp(5));
    frame.setStroke(dp(1), kind == KEY_NORMAL ? UiConfig.MODULE_DIVIDER : fill);
    key.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(kind == KEY_NORMAL ? 0x33000000 : 0x55ffffff),
        frame, null));
    key.setOnClickListener(view -> {
      try {
        action.run();
      } catch (Throwable error) {
        debug("FAIL · key · " + error);
      }
    });
    // Fire on touch-down instead of waiting for the up event, and repeat the
    // destructive keys, which is what makes typing feel like a stock keyboard.
    key.setSoundEffectsEnabled(false);
    key.setOnTouchListener((view, event) -> {
      int eventAction = event.getActionMasked();
      if (eventAction == MotionEvent.ACTION_DOWN) {
        view.setPressed(true);
        if (prefs != null && prefs.getBoolean("haptic", true)) {
          view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
        }
        try {
          action.run();
        } catch (Throwable error) {
          debug("FAIL · key · " + error);
        }
        if ("⌫".equals(text)) startRepeat(action);
        return true;
      }
      if (eventAction == MotionEvent.ACTION_UP || eventAction == MotionEvent.ACTION_CANCEL) {
        view.setPressed(false);
        stopRepeat();
        return true;
      }
      return true;
    });

    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, weight);
    params.setMargins(dp(1), dp(1), dp(1), dp(1));
    row.addView(key, params);
  }

  private int keyColor(int kind) {
    if (kind == KEY_MOD) return UiConfig.MODULE_SURFACE_ALT;
    if (kind == KEY_ACTION) return UiConfig.MODULE_ACCENT;
    if (kind == KEY_ACTIVE) return UiConfig.MODULE_ACCENT_ALT;
    return UiConfig.TERMINAL_KEY_BACKGROUND;
  }

  private void typeLetter(char value) {
    typeText(String.valueOf(value));
  }

  private void typeText(String text) {
    terminalInput = false;
    if (ctrl && text.length() == 1) {
      char code = control(text.charAt(0));
      ctrl = false;
      rebuildKeyboard();
      if (code != 0) send(active, String.valueOf(code));
      return;
    }
    if (caps && text.length() == 1 && Character.isLetter(text.charAt(0))) {
      text = text.toUpperCase(Locale.US);
    }
    if (active != null) {
      if (active.cursor == active.line.length()) active.line.append(text);
      else active.line.insert(active.cursor, text);
      active.cursor += text.length();
    }
    send(active, text);
    if (symbols && text.length() == 1 && isSpecial(text.charAt(0))) recordSpecial(text);
    updateSuggestions();
  }

  private boolean isPrimarySpecial(char value) {
    return value == ',' || value == '.' || value == '?' || value == '\'';
  }

  private boolean isSpecial(char value) {
    return value > 32 && value < 127 && !Character.isLetterOrDigit(value) && !isPrimarySpecial(value);
  }

  private void recordSpecial(String value) {
    if (value == null || value.length() != 1) return;
    char character = value.charAt(0);
    if (!isSpecial(character)) return;
    if (specialUsage[character] < 999999) specialUsage[character]++;
    if (++specialTyped >= 5) {
      specialTyped = 0;
      adaptSpecials();
    }
  }

  private void adaptSpecials() {
    List<Character> ranked = new ArrayList<>();
    for (int code = 33; code < 128; code++) {
      char character = (char) code;
      if (specialUsage[code] < 2 || Character.isLetterOrDigit(character) || isPrimarySpecial(character)) continue;
      ranked.add(character);
    }
    java.util.Collections.sort(ranked, (left, right) ->
        Integer.compare(specialUsage[right], specialUsage[left]) != 0
            ? Integer.compare(specialUsage[right], specialUsage[left])
            : Character.compare(left, right));
    for (char candidate : ranked) {
      if (containsSpecial(candidate)) continue;
      int slot = leastUsedSlot();
      if (slot < 0 || specialUsage[candidate] <= specialUsage[specials[slot].charAt(0)]) continue;
      specials[slot] = String.valueOf(candidate);
    }
    saveSpecials();
  }

  private boolean containsSpecial(char character) {
    for (String special : specials) {
      if (special != null && !special.isEmpty() && special.charAt(0) == character) return true;
    }
    return false;
  }

  private int leastUsedSlot() {
    int best = -1;
    int bestUsage = Integer.MAX_VALUE;
    for (int index = 0; index < specials.length; index++) {
      char current = specials[index].charAt(0);
      int usage = specialUsage[current];
      if (usage < bestUsage) {
        bestUsage = usage;
        best = index;
      }
    }
    return best;
  }

  private void loadSpecials() {
    if (prefs == null) return;
    try {
      org.json.JSONObject usage = new org.json.JSONObject(prefs.getString("specialUsage", "{}"));
      java.util.Iterator<String> keys = usage.keys();
      while (keys.hasNext()) {
        String key = keys.next();
        if (key.length() != 1) continue;
        char character = key.charAt(0);
        if (character < specialUsage.length) specialUsage[character] = usage.optInt(key);
      }
      org.json.JSONArray slots = new org.json.JSONArray(prefs.getString("specialSlots", "[]"));
      for (int index = 0; index < specials.length && index < slots.length(); index++) {
        String value = slots.optString(index, "");
        if (value.length() == 1 && isSpecial(value.charAt(0))) specials[index] = value;
      }
    } catch (Exception ignored) {
    }
  }

  private void saveSpecials() {
    if (prefs == null) return;
    try {
      org.json.JSONObject usage = new org.json.JSONObject();
      for (int code = 33; code < specialUsage.length; code++) {
        if (specialUsage[code] > 0) usage.put(String.valueOf((char) code), specialUsage[code]);
      }
      org.json.JSONArray slots = new org.json.JSONArray();
      for (String special : specials) slots.put(special);
      prefs.edit().putString("specialUsage", usage.toString())
          .putString("specialSlots", slots.toString()).apply();
    } catch (Exception ignored) {
    }
  }

  private char control(char value) {
    if (value >= 'a' && value <= 'z') return (char) (value - 'a' + 1);
    if (value >= 'A' && value <= 'Z') return (char) (value - 'A' + 1);
    if (value == ' ') return 0;
    if (value == '[') return 0x1b;
    if (value == '\\') return 0x1c;
    if (value == ']') return 0x1d;
    if (value == '^') return 0x1e;
    if (value == '_') return 0x1f;
    return value;
  }

  private void rebuildKeyboard() {
    if (keyboardRows != null) keyboardRows.post(this::buildKeyboard);
  }

  /** Filter learned vocabulary and next-word grammar for the current line. */
  private void updateSuggestions() {
    if (suggestionRow == null || suggestionScroll == null || predictor == null) return;
    String line = active == null ? "" : active.line.toString();
    int cursor = active == null ? 0 : active.cursor;
    List<String> suggestions = predictor.suggest(line, cursor, 8);
    suggestionRow.removeAllViews();
    if (suggestions.isEmpty()) {
      suggestionScroll.setVisibility(View.GONE);
      return;
    }
    suggestionScroll.setVisibility(View.VISIBLE);
    for (final String word : suggestions) {
      Button item = chip(word, () -> applySuggestion(word));
      item.setTextSize(10);
      item.setTextColor(0xff000000);
      item.setBackgroundColor(0xffffffff);
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(20));
      params.setMargins(dp(1), 0, dp(1), 0);
      suggestionRow.addView(item, params);
    }
  }

  /** Replace the partial word (or paste a next word) without submitting the line. */
  private void applySuggestion(String word) {
    terminalInput = false;
    Session session = active;
    if (session == null || word == null || word.isEmpty()) return;
    int cursor = Math.max(0, Math.min(session.cursor, session.line.length()));
    String before = session.line.substring(0, cursor);
    String prefix = WordPredictor.prefix(before, cursor);
    if (prefix.isEmpty()) {
      String insert = word + " ";
      if (cursor == session.line.length()) session.line.append(insert);
      else session.line.insert(cursor, insert);
      session.cursor = cursor + insert.length();
      send(session, insert);
      if (predictor != null) predictor.learnWord(word);
    } else {
      // Append only the missing suffix. Sending backspaces to replace the prefix can erase
      // real text when the terminal cursor or echoed line has drifted, which is exactly how
      // autocomplete kept overwriting input. Appending cannot remove existing text.
      if (word.length() <= prefix.length()
          || !word.regionMatches(true, 0, prefix, 0, prefix.length())) {
        updateSuggestions();
        return;
      }
      String suffix = word.substring(prefix.length());
      session.line.insert(cursor, suffix);
      session.cursor = cursor + suffix.length();
      send(session, suffix);
      if (predictor != null) predictor.learnWord(word);
    }
    terminalInput = true;
    if (terminal != null) js("focusTerminal(" + session.number + ")");
    else if (root != null) root.requestFocus();
    updateSuggestions();
  }

  private void clearCtrl() {
    if (!ctrl) return;
    ctrl = false;
    rebuildKeyboard();
  }

  private void backspace() {
    terminalInput = false;
    clearCtrl();
    if (active != null && active.cursor > 0) {
      active.line.deleteCharAt(active.cursor - 1);
      active.cursor--;
    } else if (active != null && active.line.length() > 0 && active.cursor == 0) {
      // Keep the tracked line aligned with a leading backspace sent to the PTY.
    }
    send(active, "\u007f");
    updateSuggestions();
  }

  private void startRepeat(Runnable action) {
    stopRepeat();
    repeatTask = () -> {
      action.run();
      keyHandler.postDelayed(repeatTask, 55);
    };
    keyHandler.postDelayed(repeatTask, 380);
  }

  private void stopRepeat() {
    if (repeatTask != null) {
      keyHandler.removeCallbacks(repeatTask);
      repeatTask = null;
    }
  }

  private void enter() {
    terminalInput = false;
    clearCtrl();
    Session session = active;
    if (session != null) recordCommand(session);
    // CR submits a line. LF would insert a newline inside TUI prompt boxes.
    send(session, "\r");
    updateSuggestions();
  }

  private void sendKey(String code) {
    terminalInput = false;
    clearCtrl();
    send(active, code);
  }

  /** Adapter from the KB module's generic Android key events to shell escapes. */
  private final class ShellKeyboardTarget implements KeyboardV1.Target {
    @Override public void text(String text) {
      if (closed || text == null || text.isEmpty()) return;
      terminalInput = false;
      typeText(text);
    }

    @Override public void key(int keyCode, int metaState) {
      if (closed) return;
      if ((metaState & KeyEvent.META_CTRL_ON) != 0 && keyCode >= KeyEvent.KEYCODE_A
          && keyCode <= KeyEvent.KEYCODE_Z) {
        char code = control((char) ('a' + keyCode - KeyEvent.KEYCODE_A));
        if (code != 0) sendKey(String.valueOf(code));
        return;
      }
      switch (keyCode) {
        case KeyEvent.KEYCODE_DEL: backspace(); return;
        case KeyEvent.KEYCODE_FORWARD_DEL: sendKey("\u001b[3~"); return;
        case KeyEvent.KEYCODE_ENTER: enter(); return;
        case KeyEvent.KEYCODE_ESCAPE: sendKey("\u001b"); return;
        case KeyEvent.KEYCODE_TAB: sendKey("\t"); return;
        case KeyEvent.KEYCODE_DPAD_LEFT: sendKey("\u001b[D"); return;
        case KeyEvent.KEYCODE_DPAD_UP: sendKey("\u001b[A"); return;
        case KeyEvent.KEYCODE_DPAD_DOWN: sendKey("\u001b[B"); return;
        case KeyEvent.KEYCODE_DPAD_RIGHT: sendKey("\u001b[C"); return;
        case KeyEvent.KEYCODE_MOVE_HOME: sendKey("\u001b[H"); return;
        case KeyEvent.KEYCODE_MOVE_END: sendKey("\u001b[F"); return;
        case KeyEvent.KEYCODE_PAGE_UP: sendKey("\u001b[5~"); return;
        case KeyEvent.KEYCODE_PAGE_DOWN: sendKey("\u001b[6~"); return;
        default:
      }
    }
  }

  private void recordCommand(Session session) {
    String command = session.line.toString().trim();
    session.line.setLength(0);
    session.cursor = 0;
    if (command.isEmpty()) return;
    if(session.history.isEmpty() || !session.history.get(session.history.size()-1).equals(command))session.history.add(command);
    if(session.history.size()>300)session.history.remove(0);
    scheduleSave();
    if (predictor != null) predictor.learn(command);
    if (!history.isEmpty() && history.get(history.size() - 1).equals(command)) return;
    history.add(command);
    while (history.size() > 300) history.remove(0);
    saveHistory();
    scheduleSave();
  }

  /** History lives in preferences so it survives tab closes, HALT and process restarts. */
  private void saveHistory() {
    if (prefs == null) return;
    JSONArray commands = new JSONArray();
    for (String command : history) commands.put(command);
    prefs.edit().putString("history", commands.toString()).apply();
  }

  private void restoreHistory() {
    if (prefs == null || !history.isEmpty()) return;
    try {
      JSONArray saved = new JSONArray(prefs.getString("history", "[]"));
      for (int entry = 0; entry < saved.length(); entry++) {
        String command = saved.optString(entry, "");
        if (!command.isEmpty()) history.add(command);
      }
    } catch (Exception ignored) {
      // A corrupt history entry starts an empty list instead of breaking the shell.
    }
  }

  private int dp(int value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }

  private LinearLayout row() {
    LinearLayout layout = new LinearLayout(activity);
    layout.setGravity(Gravity.CENTER_VERTICAL);
    return layout;
  }

  private TextView label(String text, int size, int color) {
    TextView view = new TextView(activity);
    view.setText(text);
    view.setTextColor(color);
    view.setTextSize(size);
    view.setPadding(dp(4), dp(2), dp(4), dp(2));
    return view;
  }

  private Button chip(String text, Runnable action) {
    Button button = new Button(activity);
    button.setText(text);
    button.setTextSize(9);
    button.setTextColor(UiConfig.MODULE_BUTTON_TEXT);
    button.setIncludeFontPadding(false);
    button.setAllCaps(false);
    button.setSingleLine(true);
    button.setEllipsize(TextUtils.TruncateAt.END);
    button.setMinHeight(0);
    button.setMinimumHeight(0);
    button.setMinWidth(0);
    button.setMinimumWidth(0);
    button.setPadding(dp(5), 0, dp(5), 0);
    button.setBackgroundTintList(null);

    GradientDrawable frame = new GradientDrawable();
    frame.setColor(UiConfig.TERMINAL_KEY_BACKGROUND);
    frame.setCornerRadius(dp(6));
    frame.setStroke(dp(1), UiConfig.MODULE_DIVIDER);
    button.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x33ffffff), frame, null));
    button.setOnClickListener(view -> {
      debug("RUN · " + text);
      try {
        action.run();
      } catch (Throwable error) {
        debug("FAIL · " + text + " · " + error.getClass().getSimpleName()
            + ": " + String.valueOf(error.getMessage()));
      }
    });
    return button;
  }

  private void debug(String message) {
    // Surface failures in the LOGGER module, not only the local status strip.
    if (message != null) {
      String lower = message.toLowerCase(Locale.US);
      if (lower.contains("fail") || lower.contains("error") || lower.contains("unavailable")
          || lower.contains("not running") || lower.contains("launch failed")) {
        logHost("error", message);
      }
    }
    ui(() -> {
      if (debugText == null) return;
      String time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date());
      debugText.setText(time + " · " + message);
    });
  }

  private void logHost(String action, String detail) {
    Host owner = host;
    if (owner == null) return;
    try {
      owner.log(action, detail);
    } catch (Throwable ignored) {
      // Logging must never break the shell.
    }
  }

  private View navRow() {
    LinearLayout nav = row();
    String[][] items = {
        {"Files", "files"},
        {"Capsule","capsule"},
        {"</> GOD", "god"},
        {">_ START", "start"},
        {"⚙ STORAGE", "storage"},
        {"↻ REINSTALL", "repair"}
    };
    for (String[] item : items) {
      Button button = chip(item[0], () -> runNav(item[1]));
      button.setTextSize(8);
      nav.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }
    return nav;
  }

  private void runNav(String action) {
    switch (action) {
      case "files":
        new AlertDialog.Builder(activity).setTitle("Files").setItems(
            new String[]{"Browse files","Open terminal here","Insert path","SCP sync"},
            (d,i)->{if(i==3)scpSync();else pickPath(i);}).show();
        break;
      case "project":
        openProjectTree();
        break;
      case "capsule":
        capsule();

        break;
      case "god":
        activity.finish();
        break;
      case "start":
        startShell();
        break;
      case "storage":
        storage();
        break;
      default:
        repair();
        break;
    }
  }

  private void openProjectTree() {
    try {
      if (host.moduleVersion("mod8").isEmpty()) throw new IOException("Install and activate FILES");
      Intent pick = new Intent().setClassName(activity, "in.otrail.ModuleActivity")
          .putExtra("id", "mod8").putExtra("tpPicker", "project");
      activity.startActivityForResult(pick, TERMINAL_HERE);
    } catch (Exception error) { show(error.toString()); }
  }

  private void pickPath(int action){
    try{
      if(host.moduleVersion("mod8").isEmpty())throw new IOException("Install and activate FILES");
      Intent pick=new Intent().setClassName(activity,"in.otrail.ModuleActivity").putExtra("id","mod8");
      if(action==0){activity.startActivity(pick);return;}
      if(active==null){show("Select a shell tab first");return;}
      pickerTab=active.number;
      activity.startActivityForResult(pick.putExtra("tpPicker","terminal"),action==1?TERMINAL_HERE:INSERT_PATH);
    }catch(Exception e){show(e.toString());}
  }

  @Override public void activityResult(int request,int result,Intent data){
    if((request!=INSERT_PATH && request!=TERMINAL_HERE)||result!=Activity.RESULT_OK||data==null)return;
    try{
      Session target=null;for(Session tab:sessions)if(tab.number==pickerTab)target=tab;
      if(target==null)throw new IOException("Selected tab was closed");
      String reference=data.getStringExtra("tpFile");
      if(reference==null)throw new IOException("FILES returned no selection");
      Uri uri=Uri.parse(reference);
      if(!"file".equals(uri.getScheme()))throw new IOException("Import this URI through FILES first");
      File file=new File(uri.getPath()).getCanonicalFile();
      if(request==TERMINAL_HERE && !file.isDirectory())file=file.getParentFile();
      if(file==null || !file.canRead() || (file.isDirectory()&&!file.canExecute()))
        throw new IOException("The app no longer has access to this path");
      String path=backendPath(target.android,file);
      for(int i=0;i<path.length();i++)if(Character.isISOControl(path.charAt(i)))
        throw new IOException("Control characters cannot be inserted into a terminal");
      if(request==INSERT_PATH){if(!target.running)throw new IOException("Selected tab is not running");send(target,quote(path));}
      else addBackend(target.android,file);
    }catch(Exception e){show(e.toString());}
  }

  private String backendPath(boolean android,File f)throws Exception{
    if(android)return f.getCanonicalPath();
    List<File> roots=new ArrayList<>(Arrays.asList(rootfs(),host.privateDirectory(),new File(activity.getApplicationInfo().dataDir)));
    List<String> mounts=new ArrayList<>(Arrays.asList("","/shell-data","/app-data"));
    if(activity.getExternalFilesDir(null)!=null){roots.add(activity.getExternalFilesDir(null));mounts.add("/external-app");}
    if(Environment.isExternalStorageManager()){roots.add(Environment.getExternalStorageDirectory());mounts.add("/shared-storage");}
    for(int i=0;i<roots.size();i++){
      java.nio.file.Path base=roots.get(i).getCanonicalFile().toPath();
      if(f.toPath().startsWith(base))return mounts.get(i)+"/"+base.relativize(f.toPath());
    }
    throw new IOException("This folder is outside the Debian mounts");
  }

  private void capsule(){
    final android.widget.EditText script=new android.widget.EditText(activity);
    script.setHint("Shell script, or GPU arguments");
    final android.widget.Spinner backend=new android.widget.Spinner(activity);
    String[] choices={"deb","android","gpu"};
    backend.setAdapter(new android.widget.ArrayAdapter<String>(activity,android.R.layout.simple_spinner_dropdown_item,choices));
    LinearLayout form=new LinearLayout(activity);form.setOrientation(1);form.addView(backend);form.addView(script);
    new AlertDialog.Builder(activity).setTitle("Execute capsule").setView(form).setNegativeButton("Cancel",null)
      .setPositiveButton("Run",(d,w)->dispatchCapsule((String)backend.getSelectedItem(),script.getText().toString())).show();
  }

  // Only explicit capsule submissions enter this dispatcher. PTY data never passes through it.
  private void dispatchCapsule(String backend,String source){
    if(source.length()>8192 || source.indexOf(0)>=0){show("Invalid capsule");return;}
    Session tab=active;
    if("gpu".equals(backend)){
      if(tab==null || tab.runtime==null || !tab.running){show("GPU requires Device Shell on a running tab");return;}
      if(!source.matches("(info|selftest|run vector-add( [0-9]{1,5})?)")){show("Use info, selftest or run vector-add [count]");return;}
      runCapsule(tab,"gpu "+source);return;
    }
    boolean android="android".equals(backend);
    if(!android && !"deb".equals(backend)){show("Unknown capsule backend");return;}
    if(tab==null || tab.android!=android || !tab.running){
      tab=null;
      for(Session candidate:sessions)if(candidate.android==android && candidate.running){tab=candidate;break;}
    }
    if(tab==null){show("Open a running "+backend+" tab first");return;}
    switchSession(tab);
    runCapsule(tab,source);
  }
  private void runCapsule(Session tab,String source){
    Capsules channel=tab.capsules;
    if(channel==null){show("Capsule channel unavailable");return;}
    io.execute(()->{
      try{String result=channel.run(source);ui(()->new AlertDialog.Builder(activity)
          .setTitle("Capsule · tab "+tab.number).setMessage(result).setPositiveButton("Close",null).show());}
      catch(Exception e){show("Capsule: "+e.getMessage());}
    });
  }

  private void addBackend(boolean android,File cwd){
    Session session=createSession();session.android=android;session.cwd=cwd;
    switchSession(session);buildTabs();launch(session);scheduleSave();
  }

  private File godDirectory() {
    return godDirectory(host);
  }

  private File godDirectory(Host ownerHost) {
    try {
      return ownerHost.moduleDirectory("mod1");
    } catch (Exception error) {
      Activity owner = activity;
      return new File(owner == null ? new File("/") : owner.getFilesDir(), "modules/data/mod1");
    }
  }

  private File rootfs() {
    return new File(godDirectory(), "debian/rootfs");
  }

  private File rootfs(Host ownerHost) {
    return new File(godDirectory(ownerHost), "debian/rootfs");
  }

  private File bash() {
    return new File(rootfs(), "usr/bin/bash");
  }

  private File bash(Host ownerHost) {
    return new File(rootfs(ownerHost), "usr/bin/bash");
  }

  private void setup(boolean force) {
    io.execute(() -> {
      try {
        if (!force && bash().isFile()) {
          ui(this::ensureShells);
          return;
        }
        if (host.moduleVersion("mod1").isBlank()) {
          show("Install and activate GOD first — it now carries the Debian image.");
          return;
        }
        JSONObject state = new JSONObject(host.moduleTaskStatus("mod1"));
        if (!state.optBoolean("busy")) {
          show("Installing the Debian image from GOD…");
          host.startModuleTask("mod1", new JSONObject()
              .put("action", "shellSetup")
              .put("force", force)
              .toString());
        } else {
          show("Installing image · " + state.optInt("percent") + "%");
        }
        setupRequested = true;
      } catch (Exception error) {
        show("Setup unavailable: " + error.getMessage());
        debug("FAIL · setup · " + error);
      }
    });
  }

  private void repair() {
    confirm("Repair the Debian image?",
        "Every shell tab closes and the Debian root filesystem is deleted and extracted again. "
            + "Files you saved inside the image, including /root, are lost.",
        () -> {
          closeSessions();
          setup(true);
        });
  }

  /** Header actions that end or wipe a session ask before running. */
  private void confirm(String title, String message, Runnable action) {
    Activity owner = activity;
    if (owner == null) return;
    new AlertDialog.Builder(owner)
        .setTitle(title)
        .setMessage(message)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Continue", (dialog, which) -> action.run())
        .show();
  }

  private void startShell() {
    if ((active==null || !active.android) && !bash().isFile()) {
      setup(false);
      return;
    }
    Session session = active;
    if (session == null) {
      newSession();
      return;
    }
    if (session.process != null) {
      show("This tab is already running");
      return;
    }
    session.exited = false;
    launch(session);
  }

  private final Runnable poll = this::pollNow;
  private final Runnable save = this::saveState;

  private void pollNow() {
    if (closed || activity == null) return;
    try {
      if (active!=null && active.android && !setupRequested) {
        if(active.running)show(ANDROID_LABEL);
      } else if (active==null && host.moduleVersion("mod1").isEmpty()) {
        show("Choose + TAB to open Android Device Shell");
      } else if (bash().isFile()) {
        setupRequested = false;
        ensureShells();
      } else {
        JSONObject state = new JSONObject(host.moduleTaskStatus("mod1"));
        String phase = state.optString("phase", "Waiting for GOD");
        if (state.optBoolean("busy")) phase += " · " + state.optInt("percent") + "%";
        show(phase);
        if (!state.optBoolean("busy") && setupRequested) {
          String log = state.optString("log", "");
          if (!log.isBlank()) append(active, tail(log, 400));
          setupRequested = false;
        }
      }
    } catch (Exception error) {
      debug("FAIL · status poll · " + error);
    }
    if (activity != null) handler.postDelayed(poll, 1500);
  }

  private void scheduleSave() {
    handler.removeCallbacks(save);
    handler.postDelayed(save, 1200);
  }

  /** Snapshot tabs so a process restart can restore their transcripts and history. */
  private void saveState() {
    Host owner = host;
    if (owner == null) return;
    try {
      JSONObject state = new JSONObject();
      state.put("active", active == null ? 0 : active.number);
      state.put("next", nextTab);
      JSONArray tabs = new JSONArray();
      for (Session session : sessions) {
        JSONObject item = new JSONObject();
        item.put("number", session.number);
        item.put("android",session.android);item.put("tabHistory",new JSONArray(session.history));
        if(session.cwd!=null)item.put("cwd",session.cwd.getPath());
        item.put("cols", session.cols);
        item.put("rows", session.rows);
        synchronized (session.scrollback) {
          item.put("scrollback", session.scrollback.toString());
        }
        tabs.put(item);
      }
      state.put("tabs", tabs);
      File file = new File(owner.privateDirectory(), "sessions.json");
      byte[] bytes = state.toString().getBytes(StandardCharsets.UTF_8);
      io.execute(() -> {
        File temporary = new File(file.getPath() + ".tmp");
        try {
          java.nio.file.Files.write(temporary.toPath(), bytes);
          if (!temporary.renameTo(file)) {
            java.nio.file.Files.write(file.toPath(), bytes);
            temporary.delete();
          }
        } catch (Exception error) {
          debug("State save · " + error.getMessage());
        }
      });
    } catch (Exception error) {
      debug("State snapshot · " + error.getMessage());
    }
  }

  private int restoreState() {
    if (host == null || !sessions.isEmpty()) return 0;
    File file = new File(host.privateDirectory(), "sessions.json");
    if (!file.isFile()) return 0;
    try {
      JSONObject state = new JSONObject(new String(
          java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
      JSONArray tabs = state.optJSONArray("tabs");
      if (tabs == null) return 0;
      int activeNumber = state.optInt("active", 0);
      int maximum = UiConfig.TERMINAL_SCROLLBACK_CHARS;
      for (int index = 0; index < tabs.length(); index++) {
        JSONObject item = tabs.optJSONObject(index);
        if (item == null) continue;
        int number = item.optInt("number", 0);
        if (number <= 0) number = ++nextTab;
        else nextTab = Math.max(nextTab, number);
        Session session = new Session(number);
        session.android=item.optBoolean("android",false);
        if(item.has("cwd"))session.cwd=new File(item.optString("cwd"));
        JSONArray entries=item.optJSONArray("tabHistory");
        if(entries!=null)for(int j=0;j<entries.length();j++)session.history.add(entries.optString(j));
        else if(!session.android)session.history.addAll(history);
        String text = item.optString("scrollback", "");
        if (text.length() > maximum) text = text.substring(text.length() - maximum);
        session.scrollback.append(text);
        JSONArray legacy = item.optJSONArray("history");
        if (legacy != null) {
          for (int entry = 0; entry < legacy.length(); entry++) {
            String command = legacy.optString(entry, "");
            if (!command.isEmpty() && !history.contains(command)) history.add(command);
          }
        }
        session.cols = Math.max(2, Math.min(1000, item.optInt("cols", 80)));
        session.rows = Math.max(1, Math.min(1000, item.optInt("rows", 24)));
        sessions.add(session);
      }
      return activeNumber;
    } catch (Exception error) {
      debug("State restore · " + error.getMessage());
      return 0;
    }
  }

  private void ensureShells() {
    if (closed || !bash().isFile()) return;
    if (sessions.isEmpty()) {
      Session session = createSession();
      switchSession(session);
    }
    for (Session session : new ArrayList<>(sessions)) {
      if (!session.exited && session.process == null && !session.launching) launch(session);
    }
  }

  private Session createSession() {
    Session session = new Session(++nextTab);
    sessions.add(session);
    return session;
  }

  private void newSession() {
    if (!bash().isFile()) {
      setup(false);
      return;
    }
    Session session = createSession();
    switchSession(session);
    buildTabs();
    launch(session);
    scheduleSave();
  }

  private void switchSession(Session session) {
    if (session == null || session == active) {
      if (terminalInput && terminal != null) js("focusTerminal(" + session.number + ")");
      else root.requestFocus();
      return;
    }
    active = session;
    js("select(" + session.number + ")");
    replay(session);
    buildTabs();
    updateSuggestions();
    scheduleSave();
    if (terminalInput && terminal != null) js("focusTerminal(" + session.number + ")");
    else root.requestFocus();
  }

  private void closeSession(Session session) {
    if (session == null) return;
    session.exited = true;
    session.running = false;
    Process process = session.process;
    if (process != null) process.destroy();
    sessions.remove(session);
    js("drop(" + session.number + ")");
    scheduleSave();
    if (active == session) {
      active = null;
      if (!sessions.isEmpty()) {
        switchSession(sessions.get(0));
      }
    }
    buildTabs();
  }

  private void buildTabs() {
    if (tabsRow == null) return;
    tabsRow.removeAllViews();
    for (Session session : sessions) {
      String title = (session.android?"Android ":"Deb ")+(session == active ? "● " : "") + session.number + (session.running ? "" : " ×");
      Button tab = chip(title, () -> switchSession(session));
      tab.setTextSize(9);
      tab.setContentDescription("Switch to shell tab " + session.number);
      tab.setOnLongClickListener(view -> {
        new AlertDialog.Builder(activity)
            .setTitle("Shell " + session.number)
            .setItems(new String[] {"Use as main shell", "Close tab"}, (dialog, which) -> {
              if (which == 0) {
                if (prefs != null) prefs.edit().putInt("mainShell", session.number).apply();
                status.setText("Main shell set to " + session.number);
              } else {
                closeSession(session);
              }
            })
            .show();
        return true;
      });
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(28));
      params.setMargins(dp(1), 0, dp(1), 0);
      tabsRow.addView(tab, params);
    }
    Button add = chip("+ TAB", () -> new AlertDialog.Builder(activity).setTitle("New tab").setItems(new String[]{"Debian Bash","Android Device Shell · app permissions"},(d,i)->addBackend(i==1,null)).show());
    add.setTextSize(9);
    tabsRow.addView(add, new LinearLayout.LayoutParams(dp(64), dp(28)));
  }

  private void launch(Session session) {
    if (closed || session == null || session.exited) return;
    Activity owner = activity;
    Host ownerHost = host;
    if (owner == null || ownerHost == null) return;
    synchronized (session) {
      if (session.process != null || session.launching) return;
      session.launching = true;
    }
    io.execute(() -> {
      try {
        if(session.android)session.runtime=in.otrail.DeviceShellHost.open(owner);
        else if(!ownerHost.moduleVersion("mod15").isEmpty()){
          try{session.runtime=in.otrail.DeviceShellHost.open(owner);}
          catch(Exception e){append(session,"\n[Device Shell commands unavailable: "+e.getMessage()+"]\n");}
        }
        session.capsules=new Capsules(ownerHost.privateDirectory(),ownerHost.packageFile());
        Process process=session.android?session.runtime.android(session.cwd,session.ttyFile,session.rows,session.cols,session.capsules.dir,session.number):
            launchDebian(owner,ownerHost,session);

        synchronized (session) {
          if (closed || session.exited) {
            process.destroy();releaseRuntime(session);
            return;
          }
          session.process = process;
          session.input = process.getOutputStream();
          session.running = true;
          session.launching = false;
        }
        append(session, "\n[Tab " + session.number
            + " ready · long-press a tab to close it · exit ends this shell]\n");
        ui(() -> {
          show("Ready · " + sessions.size() + " tab(s)");
          buildTabs();
        });
        io.execute(() -> read(session, process));
        io.execute(() -> waitFor(session, process));
      } catch (Exception error) {
        synchronized (session) {
          session.launching = false;
        }
        releaseRuntime(session);session.exited=true;
        append(session, "\n[Launch failed: " + error.getMessage() + "]\n");
        show("Launch failed: " + error.getMessage());
        debug("FAIL · launch · " + error);
      }
    });
  }

  private Process launchDebian(Activity owner,Host ownerHost,Session session)throws Exception {
        File proot = new File(owner.getApplicationInfo().nativeLibraryDir, "libproot.so");
        File loader = new File(owner.getApplicationInfo().nativeLibraryDir, "libprootloader.so");
        File filesystem = rootfs(ownerHost);
        if (!proot.canExecute()) throw new IOException("Executable PRoot is missing from oTraiL");
        if (!loader.canExecute()) throw new IOException("Executable PRoot loader is missing from oTraiL");
        if (!bash(ownerHost).isFile()) throw new IOException("Install the shared Debian image from GOD first");

        List<String> command = new ArrayList<>(Arrays.asList(
            proot.getPath(),
            "--kill-on-exit",
            "--link2symlink",
            "-0",
            "-r", filesystem.getCanonicalPath(),
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys"));
        bind(command, new File("/system"), "/system");
        bind(command, new File("/vendor"), "/vendor");
        bind(command, new File("/apex"), "/apex");
        bind(command, new File(owner.getApplicationInfo().dataDir), "/app-data");
        bind(command, godDirectory(ownerHost), "/god-data");
        bind(command, ownerHost.privateDirectory(), "/shell-data");
        bind(command, owner.getExternalFilesDir(null), "/external-app");
        if (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) {
          bind(command, Environment.getExternalStorageDirectory(), "/shared-storage");
        }
        try {
          bind(command, procStatFile(ownerHost), "/proc/stat");
        } catch (Exception error) {
          debug("proc-stat unavailable · " + error.getMessage());
        }
        if(session.runtime!=null){
          bind(command,session.runtime.commands(),"/device-commands");
          File lib=new File(owner.getApplicationInfo().nativeLibraryDir);
          bind(command,lib,lib.getPath());
        }
        command.add("-w");
        command.add(session.cwd==null?"/root":backendPath(false,session.cwd));
        command.add("/usr/bin/script");
        command.add("-qfec");
        command.add("stty rows " + session.rows + " cols " + session.cols
            + "; tty > /shell-data/" + session.ttyFile.getName()
            + "; exec /usr/bin/bash --noprofile --rcfile "+quote("/shell-data/"+session.capsules.dir.getName()+"/rc")+" -i");
        command.add("/dev/null");

        ProcessBuilder builder = in.otrail.modules.DebianMounts.launch(owner,command).redirectErrorStream(true);
        builder.environment().put("OTRAIL_CAPSULE","/shell-data/"+session.capsules.dir.getName());
        builder.environment().put("OTRAIL_TIMEOUT","/usr/bin/timeout");
        builder.environment().put("HISTFILE","/shell-data/history-deb-"+session.number);
        builder.environment().put("HOME", "/root");
        builder.environment().put("SHELL", "/usr/bin/bash");
        builder.environment().put("TERM", "xterm-256color");
        // Tell colour-aware CLIs this is a dark terminal; without it some pick a
        // light-theme palette and print black text on our near-black background.
        builder.environment().put("COLORFGBG", "15;0");
        builder.environment().put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        builder.environment().put("LANG", "C.UTF-8");
        builder.environment().put("PROOT_TMP_DIR", owner.getCacheDir().getPath());
        builder.environment().put("PROOT_LOADER", loader.getPath());

        if(session.runtime!=null){
          builder.environment().put("OTRAIL_BACKEND","deb");
          builder.environment().put("OTRAIL_GPU_SOCKET",session.runtime.socket());
          builder.environment().put("OTRAIL_GPU_CLIENT","/device-commands/gpu");
          builder.environment().put("OTRAIL_COMMANDS","/device-commands");
          builder.environment().put("BASH_ENV","/device-commands/rc");
          builder.environment().put("PATH","/device-commands:"+builder.environment().get("PATH"));
        }
        return builder.start();
  }

  private void releaseRuntime(Session session){
    if(session.capsules!=null){session.capsules.close();session.capsules=null;}
    if(session.runtime!=null)try{session.runtime.close();}catch(IOException e){debug(e.toString());}
    session.runtime=null;
  }
  /**
   * Android kernels may hide /proc/stat's btime line from PRoot guests, which makes
   * procps print "unable to get system boot time". Bind a small compatible stat file.
   */
  private File procStatFile(Host ownerHost) throws IOException {
    File result = new File(ownerHost.privateDirectory(), "proc-stat");
    String stat = "";
    try {
      stat = new String(java.nio.file.Files.readAllBytes(
          java.nio.file.Paths.get("/proc/stat")), StandardCharsets.UTF_8);
    } catch (Exception ignored) {
      // The host may deny /proc/stat; the synthetic btime below is enough for procps.
    }
    if (!stat.contains("btime ")) {
      long boot = (System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()) / 1000L;
      if (stat.isEmpty()) stat = "cpu  0 0 0 0 0 0 0 0 0 0\n";
      if (!stat.endsWith("\n")) stat += "\n";
      stat += "btime " + boot + "\n";
    }
    java.nio.file.Files.write(result.toPath(), stat.getBytes(StandardCharsets.UTF_8));
    result.setReadable(true, false);
    return result;
  }

  private void bind(List<String> command, File file, String guest) throws IOException {
    if (file == null || !file.exists()) return;
    command.add("-b");
    command.add(file.getCanonicalPath() + ":" + guest);
  }

  private void read(Session session, Process process) {
    try (java.io.Reader input = new java.io.InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
      char[] buffer = new char[8192];
      int count;
      while ((count = input.read(buffer)) >= 0) {
        if (!session.sizeSent && session.ttyFile.length() > 0) {
          session.sizeSent = true; resize(session);
        }
        append(session, new String(buffer, 0, count));
      }
    } catch (Exception error) {
      if (!closed && process.isAlive()) append(session, "\n[output error: " + error + "]\n");
      debug("FAIL · shell output · " + error);
    }
  }

  private void waitFor(Session session, Process process) {
    int code = -1;
    try {
      code = process.waitFor();
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      debug("FAIL · shell wait interrupted");
    }
    synchronized (session) {
      if (session.process == process) {
        session.process = null;
        session.input = null;
        session.running = false;
        session.exited = true;
      }
    }
    releaseRuntime(session);
    session.ttyFile.delete();
    int exit = code;
    append(session, "\n[Shell exited " + exit
        + (!session.android && exit == 159 ? " · Android blocked PRoot; tap REINSTALL" : "") + "]\n");
    ui(() -> {
      show("Tab " + session.number + " exited · " + exit);
      buildTabs();
    });
  }

  private void send(Session session, String text) {
    if (session == null) {
      show("Shell is not running · tap + TAB");
      return;
    }
    OutputStream output = session.input;
    if (output == null) {
      show("Tab " + session.number + " is not running · tap START");
      return;
    }
    inputQueue.execute(() -> {
      try {
        output.write(text.getBytes(StandardCharsets.UTF_8));
        output.flush();
      } catch (Exception error) {
        show("Send failed on tab " + session.number);
        debug("FAIL · send · " + error);
      }
    });
  }

  private void append(Session session, String chunk) {
    if (session == null || chunk == null || chunk.isEmpty()) return;
    synchronized (session.scrollback) {
      session.scrollback.append(chunk);
      int maximum = UiConfig.TERMINAL_SCROLLBACK_CHARS;
      if (session.scrollback.length() > maximum)
        session.scrollback.delete(0, session.scrollback.length() - maximum);
    }
    synchronized (session.pending) {
      session.pending.append(chunk);
      if (session.frameScheduled) return;
      session.frameScheduled = true;
    }
    handler.postDelayed(() -> {
      String frame;
      synchronized (session.pending) {
        frame = session.pending.toString();
        session.pending.setLength(0);
        session.frameScheduled = false;
      }
      if (sessions.contains(session) && hydrated.contains(session.number))
        js("tabs.get(" + session.number + ").term.write(" + JSONObject.quote(frame) + ")");
    }, 16);
  }

  /** Replay Java-side scrollback when a WebView tab is first shown after reattachment. */
  private void replay(Session session) {
    if (session == null || !hydrated.add(session.number)) return;
    String text;
    synchronized (session.scrollback) {
      text = session.scrollback.toString();
    }
    if (!text.isEmpty()) {
      js("tabs.get(" + session.number + ").term.write(" + JSONObject.quote(text) + ")");
    }
  }

  private void copyTerminal() {
    if (!pageReady) return;
    terminal.evaluateJavascript("selectionText()", value -> {
      if (closed) return;
      try {
        String text = new org.json.JSONArray("[" + value + "]").getString(0);
        if (text.trim().isEmpty()) {
          show("Long-press the shell to select text, then COPY");
          return;
        }
        copyToClipboard(text);
      } catch (Exception failure) { debug("Copy failed · " + failure); }
    });
  }

  /** Single clipboard path shared by the keypad, the selection bar and hardware shortcuts. */
  private boolean copyToClipboard(String text) {
    Activity owner = activity;
    if (owner == null || text == null || text.isEmpty()) return false;
    try {
      ClipboardManager clipboard =
          (ClipboardManager) owner.getSystemService(Context.CLIPBOARD_SERVICE);
      if (clipboard == null) return false;
      clipboard.setPrimaryClip(ClipData.newPlainText("oTraiL shell", text));
      show("Copied " + text.length() + " characters");
      return true;
    } catch (Exception failure) {
      debug("Clipboard write failed · " + failure);
      return false;
    }
  }

  private void pasteTerminal() {
    Session session = active;
    if (session == null) return;
    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
    if (!clipboard.hasPrimaryClip() || clipboard.getPrimaryClip() == null) {
      show("Clipboard is empty");
      return;
    }
    ClipData clip = clipboard.getPrimaryClip();
    StringBuilder text = new StringBuilder();
    for (int index = 0; index < clip.getItemCount(); index++) {
      CharSequence item = clip.getItemAt(index).coerceToText(activity);
      if (item != null) text.append(item);
    }
    if (text.length() == 0) {
      show("Clipboard is empty");
      return;
    }
    String pasted = text.toString().replace("\r\n", "\n").replace('\r', '\n');
    // Keep the tracked command line in step with pasted newlines so the next
    // Enter does not record the previous line again in the shared history.
    int start = 0;
    for (int index = 0; index < pasted.length(); index++) {
      if (pasted.charAt(index) != '\n') continue;
      session.line.append(pasted, start, index);
      session.cursor = session.line.length();
      recordCommand(session);
      session.cursor = 0;
      start = index + 1;
    }
    if (start < pasted.length()) {
      session.line.append(pasted, start, pasted.length());
      session.cursor = session.line.length();
    }
    send(session, pasted);
    if (predictor != null) predictor.learn(pasted);
    updateSuggestions();
    show("Pasted " + pasted.length() + " characters");
  }

  private void selectAll() {
    js("if(active) active.term.selectAll()");
  }

  private void showHistory() {
    final Session session = active;
    if (session == null || session.history.isEmpty()) {
      show("No commands recorded yet");
      return;
    }
    String[] commands = session.history.toArray(new String[0]);
    new AlertDialog.Builder(activity)
        .setTitle("Shell history · tab "+session.number)
        .setItems(commands, (dialog, index) -> insertHistory(session, commands[index]))
        .setNegativeButton("Close", null)
        .show();
  }

  /** Recall a command at the shell cursor without submitting it, so it can be edited. */
  private void insertHistory(Session session, String command) {
    if (session == null || command == null || command.isEmpty()) return;
    int cursor = Math.max(0, Math.min(session.cursor, session.line.length()));
    String before = session.line.substring(0, cursor);
    String prefix = WordPredictor.prefix(before, cursor);
    StringBuilder replacement = new StringBuilder(command.length() + prefix.length());
    int prefixStart = before.length() - prefix.length();
    if (!prefix.isEmpty()) {
      for (int index = 0; index < prefix.length(); index++) replacement.append('\u007f');
      session.line.delete(prefixStart, prefixStart + prefix.length());
    }
    replacement.append(command);
    session.line.insert(prefixStart < 0 ? 0 : prefixStart, command);
    session.cursor = (prefixStart < 0 ? 0 : prefixStart) + command.length();
    send(session, replacement.toString());
    updateSuggestions();
    show("History inserted · edit, then press Enter");
  }

  private void show(String message) {
    if (message != null) {
      String lower = message.toLowerCase(Locale.US);
      if (lower.contains("fail") || lower.contains("error") || lower.contains("unavailable")
          || lower.contains("not running") || lower.contains("launch")) {
        logHost("error", message);
      }
    }
    ui(() -> {
      if (status != null) status.setText(message);
    });
  }

  private void ui(Runnable action) {
    Activity current = activity;
    if (current == null || closed) return;
    current.runOnUiThread(() -> {
      if (!closed && !current.isDestroyed()) action.run();
    });
  }

  private void storage() {
    if (Build.VERSION.SDK_INT < 30) return;
    try {
      activity.startActivity(new Intent(
          Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
          Uri.parse("package:" + activity.getPackageName())));
    } catch (Exception error) {
      try {
        activity.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
      } catch (Exception ignored) {
        // The device may not expose the all-files settings page.
      }
    }
  }

  private void scpSync() {
    try {
      File config = new File(activity.getFilesDir(), "modules/data/mod1/scp.json");
      JSONObject settings = new JSONObject(new String(java.nio.file.Files.readAllBytes(config.toPath()),StandardCharsets.UTF_8));
      String remote = settings.getString("user") + "@" + settings.getString("host")
          + ":" + settings.getString("path");
      String destination = "/app-data/files/modules/data/mod1/projects/scp-workspace";
      send(active, "mkdir -p " + quote(destination)
          + " && scp -r " + quote(remote) + "/. " + quote(destination)
          + "/ && printf '%s' '{\"path\":\"/data/data/" + activity.getPackageName()
          + "/files/modules/data/mod1/projects/scp-workspace\"}'"
          + " > /app-data/files/modules/data/mod1/project.json\n");
    } catch (Exception error) {
      show("Configure SCP in GOD first: " + error.getMessage());
      debug("FAIL · SCP · " + error);
    }
  }

  private String quote(String value) {
    return "'" + value.replace("'", "'\\''") + "'";
  }

  private void exitActive() {
    Session session = active;
    if (session == null) return;
    if (session.input == null) {
      closeSession(session);
      return;
    }
    send(session, "exit\n");
    io.execute(() -> {
      try {
        Process process = session.process;
        if (process == null) return;
        if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
          process.destroy();
          if (!process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly();
        }
      } catch (InterruptedException error) {
        Thread.currentThread().interrupt();
      }
    });
  }

  private void exitAll() {
    confirm("Halt every shell?",
        "All " + sessions.size() + " shell tab(s) close and running commands are stopped.",
        () -> {
          closeSessions();
          if (host != null) host.keepProcessAlive(false);
          if (activity != null) activity.finish();
        });
  }

  private void closeSessions() {
    handler.removeCallbacks(save);
    if (host != null) {
      new File(host.privateDirectory(), "sessions.json").delete();
      new File(host.privateDirectory(), "sessions.json.tmp").delete();
    }
    for (Session session : new ArrayList<>(sessions)) {
      session.exited = true;
      session.running = false;
      Process process = session.process;
      if (process != null) process.destroy();
    }
    for (Session session : sessions) js("drop(" + session.number + ")");
    sessions.clear();
    active = null;
    buildTabs();
  }

  private static String tail(String text, int count) {
    return text.length() <= count ? text : text.substring(text.length() - count);
  }

  /** Detach the current Activity/WebView while keeping PTYs, tabs and scrollback alive. */
  @Override public void detach() {
    handler.removeCallbacks(poll);
    handler.removeCallbacks(save);
    if (host != null) host.keepProcessAlive(!sessions.isEmpty());
    if (!sessions.isEmpty()) saveState();
    if (terminal != null) {
      if (root != null) root.removeView(terminal);
      terminal.removeJavascriptInterface("Shell");
      terminal.destroy();
    }
    terminal = null;
    pageReady = false;
    waitingScripts.clear();
    hydrated.clear();
    root = null;
    tabsRow = null;
    keyboardRows = null;
    moduleKeyboard = null;
    status = null;
    tools = null;
    keypad = null;
    suggestionRow = null;
    suggestionScroll = null;
    if (predictor != null) predictor.save();
    predictor = null;
    debugText = null;
    activity = null;
    host = null;
    terminalInput = false;
  }

  @Override public void pause() {
    if (host != null && !sessions.isEmpty()) host.keepProcessAlive(true);
    if (!sessions.isEmpty()) saveState();
    if (predictor != null) predictor.save();
  }

  @Override public void close() {
    closed = true;
    stopRepeat();
    if (predictor != null) predictor.save();
    handler.removeCallbacks(poll);
    closeSessions();
    io.shutdownNow();
    inputQueue.shutdownNow();
    if (terminal != null) {
      if (root != null) root.removeView(terminal);
      terminal.removeJavascriptInterface("Shell");
      terminal.destroy();
    }
    if (host != null) host.keepProcessAlive(false);
    activity = null;
    host = null;
  }

  private final class Session {
    private final int number;
    private boolean android;
    private File cwd;
    private volatile Capsules capsules;
    private volatile in.otrail.modules.DeviceShellV1.Runtime runtime;
    private final List<String> history=new ArrayList<>();
    private final StringBuilder pending = new StringBuilder();
    private final StringBuilder scrollback = new StringBuilder();
    private final StringBuilder line = new StringBuilder();
    private int cursor;
    private final File ttyFile;
    private final Object resizeLock = new Object();
    private volatile int cols = 80, rows = 24;
    private volatile boolean running;
    private boolean sizeSent, frameScheduled, exited, launching;
    private int lastCols = -1, lastRows = -1;
    private Process process;
    private OutputStream input;
    private Session(int number) {
      this.number = number;
      ttyFile = new File(host.privateDirectory(), "tty-" + java.util.UUID.randomUUID());
    }
  }

  /** Hardware keyboards get the same editing/cursor and clipboard shortcuts as the keypad. */
  private final class KeyRoot extends LinearLayout {
    private KeyRoot(Context context) {
      super(context);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
      if (event.getAction() != KeyEvent.ACTION_DOWN) {
        return super.dispatchKeyEvent(event);
      }
      int key = event.getKeyCode();
      boolean control = event.isCtrlPressed();
      boolean shift = event.isShiftPressed();

      if (control && shift && key == KeyEvent.KEYCODE_C) {
        copyTerminal();
        return true;
      }
      if (control && shift && key == KeyEvent.KEYCODE_V) {
        pasteTerminal();
        return true;
      }
      if (control && shift && key == KeyEvent.KEYCODE_A) {
        selectAll();
        return true;
      }
      if (terminal.hasFocus()) return super.dispatchKeyEvent(event);
      if (control && key >= KeyEvent.KEYCODE_A && key <= KeyEvent.KEYCODE_Z) {
        sendKey(String.valueOf((char) (key - KeyEvent.KEYCODE_A + 1)));
        return true;
      }

      switch (key) {
        case KeyEvent.KEYCODE_DEL:
          backspace();
          return true;
        case KeyEvent.KEYCODE_FORWARD_DEL:
          sendKey("\u001b[3~");
          return true;
        case KeyEvent.KEYCODE_ENTER:
        case KeyEvent.KEYCODE_NUMPAD_ENTER:
          enter();
          return true;
        case KeyEvent.KEYCODE_TAB:
          sendKey("\t");
          return true;
        case KeyEvent.KEYCODE_ESCAPE:
          sendKey("\u001b");
          return true;
        case KeyEvent.KEYCODE_DPAD_LEFT:
          sendKey("\u001b[D");
          return true;
        case KeyEvent.KEYCODE_DPAD_UP:
          sendKey("\u001b[A");
          return true;
        case KeyEvent.KEYCODE_DPAD_DOWN:
          sendKey("\u001b[B");
          return true;
        case KeyEvent.KEYCODE_DPAD_RIGHT:
          sendKey("\u001b[C");
          return true;
        case KeyEvent.KEYCODE_MOVE_HOME:
          sendKey("\u001b[H");
          return true;
        case KeyEvent.KEYCODE_MOVE_END:
          sendKey("\u001b[F");
          return true;
        default:
          break;
      }

      int unicode = event.getUnicodeChar(event.getMetaState());
      if (unicode >= 32 && unicode != 127) {
        typeText(String.valueOf((char) unicode));
        return true;
      }
      return super.dispatchKeyEvent(event);
    }
  }
}
