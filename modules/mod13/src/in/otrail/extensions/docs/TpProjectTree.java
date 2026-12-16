package in.otrail.extensions.docs;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import in.otrail.extensions.cls.NormalizedButton;
import in.otrail.extensions.files.ProjectStorage;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Lazy project tree for the TP left pane. The root folder is a versioned project reference from
 * the FILES project picker. Children load only when a folder expands, off the UI thread, and a
 * generation counter discards late answers from a previous root.
 */
final class TpProjectTree extends LinearLayout {
  interface Listener {
    void openFile(Uri uri, String name);
    void pickFolder();
    void status(String message);
  }

  private static final String KEY_ROOT = "projectRoot";
  private static final int BG = 0xff0b0e13, SURFACE = 0xff12161d, SURFACE_ALT = 0xff171c24,
      TEXT = 0xffd8e4ec, MUTED = 0xff8494a3, ACCENT = 0xff01ff1f, CYAN = 0xff17deee,
      RED = 0xffff3838, BORDER = 0xff2a3555;

  private final Activity activity;
  private final SharedPreferences prefs;
  private final Listener listener;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final Set<String> expanded = new LinkedHashSet<>();

  private final TextView rootLabel;
  private final ScrollView scroll;
  private final LinearLayout rowsList;

  private JSONObject rootRef;
  private Node root;
  private String selectedKey;
  private int generation;
  private boolean disposed;

  private final class Node {
    final Node parent;
    final int depth;
    final String id, name, container;
    final boolean directory, google, symlink;
    final ProjectStorage.Child child;
    List<Node> children;
    boolean loading, loaded, failed;
    String error;
    int fetch;

    Node(Node parent, int depth, ProjectStorage.Child child, String id, String name,
        String container, boolean directory, boolean google, boolean symlink) {
      this.parent = parent;
      this.depth = depth;
      this.child = child;
      this.id = id;
      this.name = name;
      this.container = container;
      this.directory = directory;
      this.google = google;
      this.symlink = symlink;
    }

    String key() {
      return parent == null ? "$root" : parent.key() + "/" + id;
    }
  }

  TpProjectTree(Activity activity, SharedPreferences prefs, Listener listener) {
    super(activity);
    this.activity = activity;
    this.prefs = prefs;
    this.listener = listener;
    setOrientation(VERTICAL);
    setBackgroundColor(SURFACE);
    setPadding(dp(3), dp(3), dp(3), dp(3));

    LinearLayout header = new LinearLayout(activity);
    header.setGravity(Gravity.CENTER_VERTICAL);
    TextView title = label("PROJECT", 11, ACCENT);
    title.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
    header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    header.addView(chip("OPEN FOLDER…", new Runnable() {
      @Override public void run() { listener.pickFolder(); }
    }), new LinearLayout.LayoutParams(dp(104), dp(28)));
    header.addView(chip("⟳", new Runnable() {
      @Override public void run() { refresh(); }
    }), new LinearLayout.LayoutParams(dp(30), dp(28)));
    addView(header, new LinearLayout.LayoutParams(-1, dp(32)));

    rootLabel = label("", 9, MUTED);
    rootLabel.setSingleLine(true);
    rootLabel.setEllipsize(TextUtils.TruncateAt.MIDDLE);
    rootLabel.setPadding(dp(4), dp(3), dp(4), dp(3));
    addView(rootLabel, new LinearLayout.LayoutParams(-1, -2));

    scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    rowsList = new LinearLayout(activity);
    rowsList.setOrientation(VERTICAL);
    rowsList.setPadding(0, 0, 0, dp(12));
    scroll.addView(rowsList, new ScrollView.LayoutParams(-1, -2));
    addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    String saved = prefs.getString(KEY_ROOT, "");
    if (saved != null && !saved.isEmpty()) {
      try {
        applyRoot(saved, false);
      } catch (Exception invalid) {
        prefs.edit().remove(KEY_ROOT).apply();
        rebuild();
      }
    } else {
      rebuild();
    }
  }

  /** Install a new project root from the FILES picker and remember it. */
  void setRoot(String raw) {
    try {
      applyRoot(raw, true);
    } catch (Exception error) {
      listener.status(friendly(message(error)));
    }
  }

  private void applyRoot(String raw, boolean save) throws Exception {
    JSONObject ref = ProjectStorage.parse(raw);
    generation++;
    expanded.clear();
    selectedKey = null;
    rootRef = ref;
    root = new Node(null, 0, null, ref.optString("path"), ref.optString("name"),
        ref.optString("path"), true, false, false);
    if (save) prefs.edit().putString(KEY_ROOT, ref.toString()).apply();
    rebuild();
    loadChildren(root);
  }

  /** Reload when the pane becomes visible again. */
  void resume() {
    if (root != null && !root.loaded && !root.loading && !root.failed && root.children == null)
      loadChildren(root);
  }

  private void refresh() {
    if (rootRef == null) {
      listener.pickFolder();
      return;
    }
    generation++;
    expanded.clear();
    selectedKey = null;
    root.loaded = false;
    root.failed = false;
    root.loading = false;
    root.error = null;
    root.children = null;
    root.fetch++;
    rebuild();
    loadChildren(root);
  }

  private void loadChildren(final Node node) {
    if (node == null || !node.directory || node.symlink) return;
    final int gen = generation;
    final int ticket = ++node.fetch;
    final JSONObject ref = rootRef;
    node.loading = true;
    node.failed = false;
    node.error = null;
    rebuild();
    final android.content.Context context = activity.getApplicationContext();
    worker.execute(new Runnable() {
      @Override public void run() {
        List<ProjectStorage.Child> rows = null;
        String failure = null;
        try {
          rows = ProjectStorage.children(context, ref, node.container);
        } catch (Exception error) {
          failure = message(error);
        }
        final List<ProjectStorage.Child> listed = rows;
        final String problem = failure;
        main.post(new Runnable() {
          @Override public void run() {
            if (disposed || gen != generation || rootRef != ref || node.fetch != ticket) return;
            node.loading = false;
            if (problem != null) {
              node.failed = true;
              node.loaded = false;
              node.error = friendly(problem);
            } else {
              node.loaded = true;
              node.children = new ArrayList<>();
              for (ProjectStorage.Child child : listed) {
                node.children.add(new Node(node, node.depth + 1, child, child.id, child.name,
                    child.id, child.directory, child.googleDocument, child.symlink));
              }
            }
            rebuild();
          }
        });
      }
    });
  }

  private void rebuild() {
    if (rowsList == null) return;
    final int scrollY = scroll == null ? 0 : scroll.getScrollY();
    rowsList.removeAllViews();
    if (rootRef == null || root == null) {
      rootLabel.setText("No project folder selected");
      rowsList.addView(note("Tap OPEN FOLDER… to choose a folder on Debian, Phone, App Data, "
          + "SFTP or Google Drive."));
      return;
    }
    rootLabel.setText(ProjectStorage.label(rootRef));
    renderChildren(root);
    if (scroll != null) scroll.post(new Runnable() {
      @Override public void run() { scroll.scrollTo(0, scrollY); }
    });
  }

  private void renderChildren(Node node) {
    if (node.loading) {
      rowsList.addView(note(indentText(node.depth, "Loading…")));
      return;
    }
    if (node.failed) {
      rowsList.addView(errorRow(node));
      return;
    }
    if (node.children == null || node.children.isEmpty()) {
      rowsList.addView(note(indentText(node.depth, "This folder is empty.")));
      return;
    }
    for (Node child : node.children) {
      rowsList.addView(row(child));
      if (child.directory && !child.symlink && expanded.contains(child.key()))
        renderChildren(child);
    }
  }

  private View row(final Node node) {
    boolean selected = node.key().equals(selectedKey);
    LinearLayout row = new LinearLayout(activity);
    row.setOrientation(HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(dp(4 + node.depth * 10), dp(5), dp(4), dp(5));
    if (selected) {
      GradientDrawable frame = new GradientDrawable();
      frame.setColor(0xff1b2a4a);
      frame.setCornerRadius(dp(5));
      row.setBackground(frame);
    }
    String marker = node.directory
        ? (node.symlink ? "↪" : (expanded.contains(node.key()) ? "▾" : "▸")) : "·";
    TextView arrow = label(marker, 11, node.directory ? CYAN : MUTED);
    arrow.setTypeface(Typeface.MONOSPACE);
    row.addView(arrow, new LinearLayout.LayoutParams(dp(15), -2));
    TextView name = label(node.name, 11, node.directory ? CYAN : TEXT);
    name.setSingleLine(true);
    name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
    if (node.directory) name.setTypeface(Typeface.DEFAULT_BOLD);
    row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
    String detail = node.google ? "Google doc" : node.symlink ? "link"
        : node.directory ? "" : ProjectStorage.size(node.child == null ? 0 : node.child.bytes);
    if (!detail.isEmpty()) {
      TextView meta = label(detail, 8, MUTED);
      meta.setPadding(dp(4), 0, 0, 0);
      row.addView(meta);
    }
    row.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View view) { clicked(node); }
    });
    return row;
  }

  private void clicked(Node node) {
    if (!node.directory) {
      openFile(node);
      return;
    }
    if (node.symlink) {
      listener.status("Symbolic link folders are not expanded.");
      return;
    }
    String key = node.key();
    if (expanded.contains(key)) expanded.remove(key);
    else {
      expanded.add(key);
      if (!node.loaded && !node.loading && !node.failed) loadChildren(node);
    }
    selectedKey = key;
    rebuild();
  }

  private void openFile(Node node) {
    try {
      Uri uri = ProjectStorage.fileUri(activity.getApplicationContext(), rootRef, node.child);
      selectedKey = node.key();
      rebuild();
      listener.openFile(uri, node.name);
    } catch (Exception error) {
      listener.status(friendly(message(error)));
    }
  }

  private View errorRow(final Node node) {
    LinearLayout box = new LinearLayout(activity);
    box.setOrientation(VERTICAL);
    box.setPadding(dp(6 + node.depth * 10), dp(4), dp(4), dp(4));
    TextView message = label(node.error == null ? "Could not list this folder." : node.error,
        10, RED);
    message.setPadding(0, 0, 0, dp(4));
    box.addView(message);
    box.addView(chip("RETRY", new Runnable() {
      @Override public void run() {
        node.failed = false;
        node.error = null;
        loadChildren(node);
      }
    }), new LinearLayout.LayoutParams(dp(64), dp(28)));
    return box;
  }

  private static String friendly(String problem) {
    if (problem == null || problem.isEmpty()) return "Could not open this location.";
    if (problem.contains("Invalid saved folder"))
      return "This location was removed from FILES. Tap OPEN FOLDER… to pick it again.";
    if (problem.contains("No such file"))
      return "This folder no longer exists. Tap OPEN FOLDER… to pick another one.";
    return problem;
  }

  private static String message(Throwable error) {
    if (error == null) return "Unknown error";
    String text = error.getMessage();
    return text == null || text.isEmpty() ? error.getClass().getSimpleName() : text;
  }

  private String indentText(int depth, String text) {
    return depth <= 0 ? text : TextUtils.join("", java.util.Collections.nCopies(depth, "  ")) + text;
  }

  void dispose() {
    disposed = true;
    generation++;
    main.removeCallbacksAndMessages(null);
    worker.shutdownNow();
  }

  private TextView note(String text) {
    TextView view = label(text, 10, MUTED);
    view.setPadding(dp(6), dp(8), dp(6), dp(8));
    return view;
  }

  private TextView label(String text, int size, int color) {
    TextView view = new TextView(activity);
    view.setText(text);
    view.setTextSize(size);
    view.setTextColor(color);
    view.setIncludeFontPadding(false);
    view.setPadding(dp(2), dp(2), dp(2), dp(2));
    return view;
  }

  private Button chip(String text, Runnable action) {
    NormalizedButton button = new NormalizedButton(activity) {
      @Override protected int backgroundColor() { return SURFACE_ALT; }
      @Override protected int strokeColor() { return BORDER; }
      @Override protected int cornerRadiusDp() { return 6; }
      @Override protected int textColor() { return TEXT; }
    };
    button.setText(text);
    button.applyStyle(in.otrail.UiConfig.STYLE_BUTTON_CHIP);
    button.setTypeface(Typeface.MONOSPACE);
    button.setAllCaps(false);
    button.setSingleLine(true);
    button.setEllipsize(TextUtils.TruncateAt.END);
    button.setPadding(dp(4), 0, dp(4), 0);
    button.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View view) {
        try { action.run(); }
        catch (Throwable error) { listener.status(message(error)); }
      }
    });
    return button;
  }

  private int dp(int value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }
}
