package in.otrail.extensions.docs;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.AlignmentSpan;
import android.text.style.BulletSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import in.otrail.extensions.cls.KbControls;
import in.otrail.extensions.cls.NormalizedButton;
import in.otrail.modules.KeyboardState;
import in.otrail.modules.ModuleV1;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * DOCS: an offline Word-document and source-code editor.
 *
 * <p>DOCX uses the module's own OOXML model. Source editing uses a token
 * highlighter and a line-number gutter. Both modes share undo/redo, find and
 * replace, save / save-as and a recent-files list. Everything stays in
 * app-private storage or the document URI chosen by the user.</p>
 */
public final class DocsModule implements ModuleV1 {
  private static final int OPEN = 7301;
  private static final int CREATE = 7302;
  private static final int PROJECT = 7303;
  private static final int MAX_TEXT = 2 * 1024 * 1024;
  private static final int MAX_DOCX = 8 * 1024 * 1024;

  // The module chrome uses exactly the host's MODULE_* palette.
  private static final int BG = 0xff0b0e13, SURFACE = 0xff12161d, SURFACE_ALT = 0xff171c24,
      HEADER = 0xff0e1218, TEXT = 0xffd8e4ec, MUTED = 0xff8494a3, ACCENT = 0xff01ff1f,
      CYAN = 0xff17deee, GREEN = 0xff55ff55, RED = 0xffff3838, AMBER = 0xffffb300,
      BORDER = 0xff2a3555, DIVIDER = 0xff232a34;
  private static final String PREFS = "mod13-docs";

  private Activity activity;
  private Host host;
  private boolean busy;


  private FrameLayout window;
  private ScrollView home;
  private LinearLayout editorScreen;
  private LinearLayout recentsList;
  private LinearLayout docTools, codeTools, findBar, contentRow;
  private HorizontalScrollView gutterScroll;
  private TextView gutter, status, title, badge, dirtyDot, findCount, homeEmpty;
  private Field input;
  private EditText findInput, replaceInput;

  private String mode = "code";
  private String language = "PLAIN";
  private String uriString;
  private String displayName = "";
  private DocxDocument docx;
  private long editRevision;
  private boolean dirty;
  private boolean loading;
  private boolean restoring;
  private boolean openAtEnd;
  private boolean wrap = true;
  private String findText = "";

  private final Handler main = new Handler(Looper.getMainLooper());
  private Runnable highlightTask;
  private Runnable snapshotTask;
  private final List<SpannableStringBuilder> undoStack = new ArrayList<>();
  private final List<SpannableStringBuilder> redoStack = new ArrayList<>();
  private SpannableStringBuilder lastPushed;

  private final List<Recent> recents = new ArrayList<>();

  private static final class Recent {
    String uri;
    String name;
    String mode;
    String language;
    long time;
  }

  /** EditText that reports selection changes so the format buttons can reflect the cursor. */
  private static final class Field extends EditText {
    Runnable selectionListener;

    Field(Context context) {
      super(context);
    }

    @Override protected void onSelectionChanged(int start, int end) {
      super.onSelectionChanged(start, end);
      if (selectionListener != null) selectionListener.run();
    }
  }

  @Override public String id() {
    return "mod13";
  }

  // ------------------------------------------------------------------ lifecycle

  @Override public View create(Activity activity, Host host) throws Exception {
    this.activity = activity;
    this.host = host;
    activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
    window = new FrameLayout(activity);
    window.setBackgroundColor(BG);
    home = buildHome();
    editorScreen = buildEditor();
    window.addView(home, new FrameLayout.LayoutParams(-1, -1));
    window.addView(editorScreen, new FrameLayout.LayoutParams(-1, -1));
    editorScreen.setVisibility(View.GONE);
    loadRecents();
    String noteFile = activity.getIntent().getStringExtra("noteFile");
    if (noteFile != null && !noteFile.isBlank()) {
      File file = new File(noteFile);
      openAtEnd = true;
      window.post(() -> load(Uri.fromFile(file), file.getName(), "code", "MARKDOWN"));
    } else if(activity.getIntent().getBooleanExtra("quickNote",false)) {
      window.post(this::quickNote);
    }
    shellLayout = new LinearLayout(activity) {
      @Override protected void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config); post(() -> updatePane());
      }
    };
    shellLayout.setOrientation(LinearLayout.HORIZONTAL);
    shellLayout.addView(window,new LinearLayout.LayoutParams(0,-1,1f));
    updatePane();
    FrameLayout frame = new FrameLayout(activity);
    frame.addView(shellLayout);
    overlay = frame;
    updateKeyboard();
    return frame;
  }

  private FrameLayout overlay;
  private LinearLayout floatingKeys;
  private boolean keyboardUnavailable;
  private void updateKeyboard() {
    if (overlay == null) return;
    boolean hardware = KeyboardState.hardwareKeyboard(activity);
    boolean show = prefs().getBoolean("floatingKeys",false) && !hardware;
    if (!show && floatingKeys != null) {
      overlay.removeView(floatingKeys);
      floatingKeys = null;
    }
    if (!show || floatingKeys != null || keyboardUnavailable) return;
    try {
      View keys = host.keyboard(activity, new in.otrail.modules.KeyboardV1.Target() {
        public void text(String value) {
          View focus = overlay.findFocus();
          if (focus instanceof EditText) {
            android.view.inputmethod.InputConnection ic = focus.onCreateInputConnection(new android.view.inputmethod.EditorInfo());
            if (ic != null) ic.commitText(value,1);
          } else if (terminal != null && terminal.hasFocus()) terminal.type(value);
        }
        public void key(int code,int meta) {
          View focus = overlay.findFocus();
          if (focus == null) return;
          long now = android.os.SystemClock.uptimeMillis();
          for(int action : new int[]{0,1}) focus.dispatchKeyEvent(new android.view.KeyEvent(now,now,action,code,0,meta));
        }
      });
      if(keys == null) throw new IllegalStateException("Activate the KB module");
      LinearLayout panel = new LinearLayout(activity);
      panel.setOrientation(LinearLayout.VERTICAL);
      panel.setBackgroundColor(SURFACE);
      panel.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
      TextView handle = label("Move keyboard",12,CYAN);
      handle.setGravity(Gravity.CENTER);
      panel.addView(handle,-1,dp(28));
      panel.addView(keys,-1,-2);
      floatingKeys = panel;
      overlay.addView(panel,new FrameLayout.LayoutParams(dp(390),-2));
      overlay.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
        public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob) {
          if(floatingKeys != panel){v.removeOnLayoutChangeListener(this);return;}
          int width = Math.min(dp(390),r-l);
          if(panel.getLayoutParams().width!=width){panel.getLayoutParams().width=width; panel.requestLayout();}
          panel.post(() -> placeKeyboard(panel,prefs().getFloat("kbX",1),prefs().getFloat("kbY",1)));
        }
      });
      handle.setOnTouchListener(new View.OnTouchListener() {
        float dx,dy;
        public boolean onTouch(View view,android.view.MotionEvent e) {
          if(e.getActionMasked()==0){dx=e.getRawX()-panel.getX();dy=e.getRawY()-panel.getY();return true;}
          float x=(e.getRawX()-dx)/Math.max(1,overlay.getWidth()-panel.getWidth());
          float y=(e.getRawY()-dy)/Math.max(1,overlay.getHeight()-panel.getHeight());
          if(e.getActionMasked()==2 || e.getActionMasked()==1) placeKeyboard(panel,x,y);
          if(e.getActionMasked()==1) prefs().edit().putFloat("kbX",Math.max(0,Math.min(1,x))).putFloat("kbY",Math.max(0,Math.min(1,y))).apply();
          return true;
        }
      });
    } catch(Exception e) {
      keyboardUnavailable = true;
      android.widget.Toast.makeText(activity,"Floating keyboard unavailable · activate KB",0).show();
    }
  }
  private void placeKeyboard(View panel,float x,float y) {
    if(panel.getParent()!=overlay)return;
    panel.setX(Math.max(0,overlay.getWidth()-panel.getWidth())*Math.max(0,Math.min(1,x)));
    panel.setY(Math.max(0,overlay.getHeight()-panel.getHeight())*Math.max(0,Math.min(1,y)));
  }
  private LinearLayout shellLayout;
  private LinearLayout leftPane;
  private FrameLayout leftContent;
  private Button shellTabButton,treeTabButton,resetShellButton;
  private TpProjectTree projectTree;
  private boolean leftTreeMode;
  private TpTerminal terminal;
  private boolean landscape(){
    return activity.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
  }
  private void updatePane(){
    if(activity==null||shellLayout==null)return;
    boolean wide=landscape();
    // The floating keyboard replaces the stock soft keyboard, so it must not open below.
    boolean hardware=KeyboardState.hardwareKeyboard(activity);
    boolean floating=prefs().getBoolean("floatingKeys",false)&&!hardware;
    boolean blockIme=wide||floating||hardware;
    for(EditText field:new EditText[]{input,findInput,replaceInput})if(field!=null)field.setShowSoftInputOnFocus(!blockIme);
    if(blockIme){
      android.view.inputmethod.InputMethodManager ime=activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
      if(ime!=null)ime.hideSoftInputFromWindow(window.getWindowToken(),0);
    }
    boolean show=wide&&prefs().getBoolean("ttyEnabled",true);
    if(show){
      if(leftPane==null)buildLeftPane();
      if(leftPane.getParent()==null)shellLayout.addView(leftPane,0,new LinearLayout.LayoutParams(0,-1,100));
      int width=prefs().getInt("ttyWidth",28);
      leftPane.setLayoutParams(new LinearLayout.LayoutParams(0,-1,width));
      window.setLayoutParams(new LinearLayout.LayoutParams(0,-1,Math.max(20,100-width)));
      applyLeftMode();
      if(terminal!=null)terminal.setFont(terminalPixels());
    }else{
      if(leftPane!=null&&leftPane.getParent()!=null)shellLayout.removeView(leftPane);
      if(terminal!=null){terminal.dispose();terminal=null;}
      window.setLayoutParams(new LinearLayout.LayoutParams(0,-1,1));
    }
    editorAppearance();
    updateKeyboard();
  }

  /** Stable left pane container: a SHELL | TREE row above one content frame. */
  private void buildLeftPane(){
    leftPane=new LinearLayout(activity);
    leftPane.setOrientation(LinearLayout.VERTICAL);
    leftPane.setBackground(panel(SURFACE,BORDER,7));
    LinearLayout tabs=new LinearLayout(activity);
    tabs.setGravity(Gravity.CENTER_VERTICAL);
    tabs.setBackgroundColor(HEADER);
    shellTabButton=chip("SHELL",()->setLeftTreeMode(false));
    treeTabButton=chip("TREE",()->setLeftTreeMode(true));
    tabs.addView(shellTabButton,new LinearLayout.LayoutParams(0,dp(30),1));
    tabs.addView(treeTabButton,new LinearLayout.LayoutParams(0,dp(30),1));
    resetShellButton=chip("PIN SHELL",()->pinShell());
    tabs.addView(resetShellButton,new LinearLayout.LayoutParams(dp(96),dp(30)));
    leftPane.addView(tabs,new LinearLayout.LayoutParams(-1,dp(32)));
    leftContent=new FrameLayout(activity);
    leftPane.addView(leftContent,new LinearLayout.LayoutParams(-1,0,1f));
    leftTreeMode=false;
  }

  private void setLeftTreeMode(boolean tree){
    leftTreeMode=tree;
    applyLeftMode();
  }

  private void applyLeftMode(){
    if(leftPane==null)return;
    if(shellTabButton!=null)shellTabButton.setTextColor(leftTreeMode?MUTED:ACCENT);
    if(treeTabButton!=null)treeTabButton.setTextColor(leftTreeMode?ACCENT:MUTED);
    if(resetShellButton!=null)resetShellButton.setVisibility(leftTreeMode?View.GONE:View.VISIBLE);
    if(leftTreeMode){
      ensureTree();
      if(terminal!=null)terminal.setVisibility(View.GONE);
      if(projectTree!=null){projectTree.setVisibility(View.VISIBLE);projectTree.resume();}
    }else{
      if(projectTree!=null)projectTree.setVisibility(View.GONE);
      ensureTerminal();
      if(terminal!=null)terminal.setVisibility(View.VISIBLE);
    }
  }

  private void ensureTerminal(){
    if(terminal!=null||leftContent==null||activity==null||host==null)return;
    terminal=new TpTerminal(activity,host,terminalPixels());
    leftContent.addView(terminal,new FrameLayout.LayoutParams(-1,-1));
    terminal.setVisibility(leftTreeMode?View.GONE:View.VISIBLE);
  }

  private void ensureTree(){
    if(projectTree!=null||leftContent==null||activity==null)return;
    projectTree=new TpProjectTree(activity,prefs(),new TpProjectTree.Listener(){
      @Override public void openFile(Uri uri,String name){openTreeFile(uri,name);}
      @Override public void pickFolder(){pickProject();}
      @Override public void status(String message){if(activity!=null)toast(message);}
    });
    leftContent.addView(projectTree,new FrameLayout.LayoutParams(-1,-1));
  }

  private void resetShell(){
    if(leftContent!=null&&terminal==null)ensureTerminal();
    if(terminal!=null)terminal.resetShell();
  }

  private void pinShell(){
    boolean pinned=!prefs().getBoolean("pinnedShell",false);
    prefs().edit().putBoolean("pinnedShell",pinned).apply();
    if(resetShellButton!=null)resetShellButton.setText(pinned?"PINNED":"PIN SHELL");
    toast(pinned?"Debian TTY pinned for this TP workspace":"Debian TTY unpinned");
  }

  private void pickProject(){
    try{
      String version=host==null?null:host.moduleVersion("mod8");
      if(version==null||version.isEmpty()||!projectPickerSupported(version)){
        alert("Update FILES","Activate FILES 1.4.4 or later to pick a project folder.",null);
        return;
      }
      Intent intent=new Intent().setClassName(activity,"in.otrail.ModuleActivity").putExtra("id","mod8")
          .putExtra("tpPicker","project");
      activity.startActivityForResult(intent,PROJECT);
    }catch(Exception e){alert("Cannot open FILES",message(e),null);}
  }

  private void openTreeFile(Uri uri,String name){
    if(activity==null||uri==null)return;
    Runnable open=()->load(uri,name,null,null);
    if(dirty)confirmDiscard(open);else open.run();
  }

  private static boolean projectPickerSupported(String value){
    try{
      String[] parts=value.split("\\.");
      int major=Integer.parseInt(parts[0]);
      int minor=parts.length>1?Integer.parseInt(parts[1]):0;
      int patch=parts.length>2?Integer.parseInt(parts[2]):0;
      return major>1||(major==1&&(minor>4||(minor==4&&patch>=4)));
    }catch(Exception e){return false;}
  }
  private void editorAppearance(){
    if(input==null)return;
    boolean doc="docx".equals(mode);
    String family=prefs().getString("editorFamily","Default");
    if("Default".equals(family))family=doc?"sans-serif-condensed":"monospace";
    input.setTypeface(Typeface.create(family,Typeface.NORMAL));
    input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,editorPixels());
    input.setLineSpacing(0,prefs().getInt("leading",100)/100f);
    if(gutter!=null){gutter.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,editorPixels());gutter.setLineSpacing(0,prefs().getInt("leading",100)/100f);}
  }
  private static int fontRange(int pixels) {
    return Math.max(5, Math.min(50, pixels));
  }

  private int editorPixels() {
    int previous = prefs().getInt("editorSize", "docx".equals(mode) ? 15 : 14);
    return fontRange(prefs().getInt("editorPx", Math.round(sp(previous))));
  }

  private int terminalPixels() {
    float density = activity.getResources().getDisplayMetrics().density;
    return fontRange(prefs().getInt("terminalPx", Math.round(prefs().getInt("ttyFont",12)*density)));
  }

  private android.widget.Spinner selector(LinearLayout form, String caption, String[] values, int selected) {
    LinearLayout row = new LinearLayout(activity);
    row.setGravity(Gravity.CENTER_VERTICAL);
    TextView name = label(caption, 14, TEXT);
    row.addView(name, new LinearLayout.LayoutParams(0,-2,1));
    android.widget.Spinner dropdown = new android.widget.Spinner(activity, android.widget.Spinner.MODE_DROPDOWN);
    dropdown.setId(View.generateViewId());
    name.setLabelFor(dropdown.getId());
    android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<String>(
        activity, android.R.layout.simple_spinner_item, values) {
      @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
        TextView value = (TextView) super.getView(position,recycled,parent);
        value.setTextColor(TEXT); value.setTextSize(14);
        return value;
      }
      @Override public View getDropDownView(int position, View recycled, android.view.ViewGroup parent) {
        TextView value = (TextView) super.getDropDownView(position,recycled,parent);
        value.setTextColor(TEXT); value.setTextSize(14);
        value.setTextColor(in.otrail.UiConfig.DIALOG_BODY_COLOR);
        value.setBackgroundColor(position==dropdown.getSelectedItemPosition()?0x337800bb:0);
        return value;
      }
    };
    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    dropdown.setAdapter(adapter);dropdown.setSelection(Math.max(0,selected));
    dropdown.setPopupBackgroundDrawable(in.otrail.AppStyle.popupBackground(activity));
    dropdown.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffc99aff));
    row.addView(dropdown,new LinearLayout.LayoutParams(dp(130),dp(44)));
    form.addView(row);
    return dropdown;
  }

  private void cfg() {
    LinearLayout form = new LinearLayout(activity);
    form.setOrientation(LinearLayout.VERTICAL);
    form.addView(label("EDITOR",11,ACCENT));
    String[] families = {"Default","monospace","sans-serif","serif"};
    android.widget.Spinner family = selector(form,"Typeface",new String[]{"Default","Monospace","Sans serif","Serif"},
        java.util.Arrays.asList(families).indexOf(prefs().getString("editorFamily","Default")));
    String[] pixels = new String[46];
    for(int i=0;i<pixels.length;i++) pixels[i]=(i+5)+" px";
    android.widget.Spinner size = selector(form,"Font size",pixels,editorPixels()-5);
    java.util.List<Integer> spacing = java.util.Arrays.asList(100,115,130,150);
    android.widget.Spinner leading = selector(form,"Line spacing",new String[]{"100%","115%","130%","150%"},
        spacing.indexOf(prefs().getInt("leading",100)));
    android.widget.Switch keyboard = new android.widget.Switch(activity);
    keyboard.setText("Floating keyboard");
    keyboard.setTextColor(TEXT);
    keyboard.setChecked(prefs().getBoolean("floatingKeys",false));
    form.addView(keyboard);
    TextView section=label("LANDSCAPE TERMINAL",11,ACCENT);
    section.setPadding(0,dp(12),0,0);form.addView(section);
    android.widget.Switch enabled = new android.widget.Switch(activity);
    enabled.setText("Show terminal"); enabled.setTextColor(TEXT); enabled.setTextSize(14);
    enabled.setChecked(prefs().getBoolean("ttyEnabled",true));
    form.addView(enabled,new LinearLayout.LayoutParams(-1,dp(44)));
    java.util.List<Integer> widths = java.util.Arrays.asList(20,24,28,32,40,50);
    android.widget.Spinner width = selector(form,"Pane width",new String[]{"20%","24%","28%","32%","40%","50%"},
        widths.indexOf(prefs().getInt("ttyWidth",28)));
    android.widget.Spinner terminalSize = selector(form,"Font size",pixels,terminalPixels()-5);
    Runnable toggle = () -> {
      width.setEnabled(enabled.isChecked());terminalSize.setEnabled(enabled.isChecked());
      ((View)width.getParent()).setAlpha(enabled.isChecked()?1f:0.5f);
      ((View)terminalSize.getParent()).setAlpha(enabled.isChecked()?1f:0.5f);
    };
    enabled.setOnCheckedChangeListener((v,checked)->toggle.run());toggle.run();
    ScrollView scroll=new ScrollView(activity);scroll.addView(form);
    scroll.setPadding(dp(16),dp(8),dp(16),0);
    new AlertDialog.Builder(activity).setTitle("TP settings").setView(scroll)
        .setNegativeButton("Cancel",null).setPositiveButton("Apply",(dialog,which)->{
          keyboardUnavailable=false;
          prefs().edit().putBoolean("floatingKeys",keyboard.isChecked()).putString("editorFamily",families[family.getSelectedItemPosition()])
              .putInt("editorPx",size.getSelectedItemPosition()+5)
              .putInt("leading",spacing.get(leading.getSelectedItemPosition()))
              .putBoolean("ttyEnabled",enabled.isChecked()).putInt("ttyWidth",widths.get(width.getSelectedItemPosition()))
              .putInt("terminalPx",terminalSize.getSelectedItemPosition()+5).apply();
          updatePane();
        }).show();
  }
  @Override public boolean backPressed() {
    if (findBar != null && findBar.getVisibility() == View.VISIBLE) {
      hideFind();
      return true;
    }
    if (editorScreen != null && editorScreen.getVisibility() == View.VISIBLE) {
      confirmDiscard(this::goHome);
      return true;
    }
    return false;
  }

  @Override public void close() {
    if(terminal!=null){terminal.dispose();terminal=null;}
    if(projectTree!=null){projectTree.dispose();projectTree=null;}
    leftPane=null;leftContent=null;shellTabButton=null;treeTabButton=null;resetShellButton=null;
    shellLayout=null;
    main.removeCallbacksAndMessages(null);
    highlightTask = null;
    snapshotTask = null;
    input = null;
    window = null;
    home = null;
    editorScreen = null;
    recentsList = null;
    docTools = null;
    codeTools = null;
    findBar = null;
    contentRow = null;
    gutterScroll = null;
    gutter = null;
    status = null;
    title = null;
    badge = null;
    dirtyDot = null;
    findCount = null;
    docx = null;
    activity = null;
    host = null;
  }

  // ------------------------------------------------------------------ home

  private ScrollView buildHome() {
    ScrollView scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(dp(12), dp(12), dp(12), dp(16));
    scroll.addView(body, new ScrollView.LayoutParams(-1, -2));

    LinearLayout heading = new LinearLayout(activity);
    heading.setGravity(Gravity.CENTER_VERTICAL);
    TextView name = label("TP", 24, ACCENT);
    name.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
    heading.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
    TextView version = label("MODULAR EDITOR", 9, MUTED);
    version.setGravity(Gravity.END);
    heading.addView(chip("CFG",this::cfg));
    heading.addView(version);
    body.addView(heading);

    TextView subtitle = label("Word documents and source code · offline, on this phone", 11, TEXT);
    subtitle.setPadding(0, dp(2), 0, dp(8));
    body.addView(subtitle);

    LinearLayout open = actionRow("OPEN FILE", "Open a .docx or any text/source file", this::openFile);
    body.addView(open, margin(0, 0, 0, 6));

    LinearLayout newRow = new LinearLayout(activity);
    newRow.addView(actionRow("NEW DOCX", "Blank Word document", this::newDocx),
        new LinearLayout.LayoutParams(0, -2, 1));
    newRow.addView(actionRow("NEW SOURCE", "Blank code file", this::newSource),
        new LinearLayout.LayoutParams(0, -2, 1));
    body.addView(newRow, margin(0, 0, 0, 12));

    LinearLayout recentHeader = new LinearLayout(activity);
    recentHeader.setGravity(Gravity.CENTER_VERTICAL);
    recentHeader.addView(label("RECENT", 11, ACCENT), new LinearLayout.LayoutParams(0, -2, 1));
    TextView clear = label("CLEAR", 9, MUTED);
    clear.setPadding(dp(8), dp(4), dp(4), dp(4));
    clear.setOnClickListener(view -> clearRecents());
    recentHeader.addView(clear);
    body.addView(recentHeader);

    recentsList = new LinearLayout(activity);
    recentsList.setOrientation(LinearLayout.VERTICAL);
    body.addView(recentsList);

    homeEmpty = label("Nothing opened yet. Recent documents appear here.", 10, MUTED);
    homeEmpty.setPadding(dp(2), dp(6), dp(2), dp(6));
    body.addView(homeEmpty);

    TextView supported = label(
        "DOCX: paragraphs, headings 1-3, bold, italic, underline, bullets, alignment and run "
        + "colours. Saving rewrites the document body; tables are flattened to paragraphs and "
        + "inline images, headers and footers are not editable here. Source files: UTF-8 text up "
        + "to 2 MB with Java, Kotlin, Python, JavaScript, TypeScript, JSON, XML/HTML, C/C++, "
        + "Shell, SQL and Markdown highlighting.", 9, MUTED);
    supported.setPadding(0, dp(14), 0, 0);
    supported.setLineSpacing(dp(2), 1.08f);
    body.addView(supported);
    return scroll;
  }

  private LinearLayout actionRow(String title, String detail, Runnable action) {
    LinearLayout row = new LinearLayout(activity);
    row.setOrientation(LinearLayout.VERTICAL);
    row.setBackground(panel(SURFACE, BORDER, 9));
    row.setPadding(dp(12), dp(9), dp(12), dp(9));
    row.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout text = new LinearLayout(activity);
    text.setOrientation(LinearLayout.VERTICAL);
    text.addView(label(title, 13, ACCENT));
    text.addView(label(detail, 9, MUTED));
    row.addView(text);
    row.setOnClickListener(view -> {
      if (!busy) action.run();
    });
    return row;
  }

  // ------------------------------------------------------------------ editor chrome

  private LinearLayout buildEditor() {
    LinearLayout root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(BG);
    root.setPadding(dp(3), dp(3), dp(3), dp(3));

    LinearLayout header = new LinearLayout(activity);
    header.setBackground(panel(HEADER, DIVIDER, 7));
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setPadding(dp(3), dp(2), dp(3), dp(2));
    header.addView(chip("←", this::confirmBack), new LinearLayout.LayoutParams(dp(34), dp(32)));
    title = label("", 12, TEXT);
    title.setSingleLine(true);
    title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
    title.setPadding(dp(5), 0, dp(5), 0);
    header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    dirtyDot = label("●", 10, AMBER);
    dirtyDot.setPadding(dp(3), 0, dp(3), 0);
    header.addView(dirtyDot);
    badge = label("CODE", 9, ACCENT);
    badge.setPadding(dp(6), dp(3), dp(6), dp(3));
    header.addView(badge);
    header.addView(chip(KbControls.label(KbControls.SAVE, "SAVE"), () -> save(false)),
        new LinearLayout.LayoutParams(dp(80), dp(32)));
    header.addView(chip("⋮", this::openMenu), new LinearLayout.LayoutParams(dp(32), dp(32)));
    root.addView(header, margin(0, 0, 0, 2));

    HorizontalScrollView toolScroll = new HorizontalScrollView(activity);
    toolScroll.setHorizontalScrollBarEnabled(false);
    LinearLayout toolHolder = new LinearLayout(activity);
    toolHolder.setOrientation(LinearLayout.HORIZONTAL);
    docTools = buildDocTools();
    codeTools = buildCodeTools();
    toolHolder.addView(docTools, new LinearLayout.LayoutParams(-2, -2));
    toolHolder.addView(codeTools, new LinearLayout.LayoutParams(-2, -2));
    toolScroll.addView(toolHolder, new HorizontalScrollView.LayoutParams(-2, -2));
    root.addView(toolScroll, new LinearLayout.LayoutParams(-1, -2));


    findBar = buildFindBar();
    root.addView(findBar, new LinearLayout.LayoutParams(-1, -2));

    contentRow = new LinearLayout(activity);
    contentRow.setOrientation(LinearLayout.HORIZONTAL);
    gutterScroll = new HorizontalScrollView(activity);
    gutterScroll.setHorizontalScrollBarEnabled(false);
    gutterScroll.setVerticalScrollBarEnabled(false);
    gutter = new TextView(activity);
    gutter.setTextSize(10);
    gutter.setTextColor(MUTED);
    gutter.setTypeface(Typeface.MONOSPACE);
    gutter.setGravity(Gravity.TOP | Gravity.END);
    gutter.setPadding(0, dp(7), dp(4), 0);
    gutter.setLineSpacing(0, 1.15f);
    gutterScroll.addView(gutter, new HorizontalScrollView.LayoutParams(-2, -2));
    contentRow.addView(gutterScroll, new LinearLayout.LayoutParams(dp(34), -1));
    gutterScroll.setVisibility(View.GONE);

    input = new Field(activity);
    input.setBackgroundColor(BG);
    input.setTextColor(TEXT);
    input.setHintTextColor(MUTED);
    input.setGravity(Gravity.TOP | Gravity.START);
    input.setPadding(dp(7), dp(6), dp(7), dp(6));
    input.setTextSize(14);
    input.setTypeface(Typeface.MONOSPACE);
    input.setLineSpacing(0, 1.15f);
    input.setHorizontallyScrolling(false);
    input.setVerticalScrollBarEnabled(true);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    input.selectionListener = () -> {
      refreshFormatButtons();
      updateStatus();
    };
    input.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
      @Override public void afterTextChanged(Editable text) {
        if (loading || restoring) return;
        editRevision++; dirty = true;
        updateDirty();
        updateStatus();
        if ("code".equals(mode)) {
          scheduleHighlight(160);
          updateGutter();
        }
        scheduleSnapshot();
      }
    });
    input.setOnScrollChangeListener((view, scrollX, scrollY, oldX, oldY) -> {
      if (gutterScroll != null) gutterScroll.scrollTo(0, scrollY);
    });
    input.setOnKeyListener((view, keyCode, event) -> {
      if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
      if (event.isCtrlPressed() && keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
        String command = KbControls.commandForKey(keyCode);
        if (command != null) {
          execute(command);
          return true;
        }
      }
      if (keyCode == KeyEvent.KEYCODE_TAB
          && "code".equals(mode)) {
        if (input.getSelectionStart() != input.getSelectionEnd() || event.isShiftPressed()) {
          indent(event.isShiftPressed());
        } else {
          pushState();
          int at = input.getSelectionStart();
          input.getText().replace(at, at, "    ");
        }
        return true;
      }
      return false;
    });
    contentRow.addView(input, new LinearLayout.LayoutParams(0, -1, 1));
    root.addView(contentRow, new LinearLayout.LayoutParams(-1, 0, 1f));

    // Ctrl+letter shortcuts for every editor command. The chip shows the key used on it.
    KbControls.addRow(activity, root, this::execute, KbControls.UNDO, KbControls.REDO,
        KbControls.INDENT, KbControls.OUTDENT, KbControls.COMMENT, KbControls.FIND,
        KbControls.WRAP, KbControls.LANGUAGE, KbControls.SAVE, KbControls.NEW_DOCX,
        KbControls.NEW_SOURCE, KbControls.OPEN_FILE);

    status = label("", 9, MUTED);
    status.setSingleLine(true);
    status.setEllipsize(TextUtils.TruncateAt.END);
    status.setBackground(panel(SURFACE, DIVIDER, 5));
    status.setPadding(dp(7), dp(4), dp(7), dp(4));
    root.addView(status, margin(0, 2, 0, 0));
    return root;
  }

  private LinearLayout buildDocTools() {
    LinearLayout tools = new LinearLayout(activity);
    tools.setOrientation(LinearLayout.HORIZONTAL);
    tools.addView(chip(KbControls.label(KbControls.UNDO, "UNDO"), this::undo), chipParams());
    tools.addView(chip(KbControls.label(KbControls.REDO, "REDO"), this::redo), chipParams());
    Button boldButton = chip("B", () -> toggleStyle(Typeface.BOLD), false);
    Button italicButton = chip("I", () -> toggleStyle(Typeface.ITALIC), false);
    Button underlineButton = chip("U", this::toggleUnderline, false);
    tools.addView(boldButton, chipParams());
    tools.addView(italicButton, chipParams());
    tools.addView(underlineButton, chipParams());
    Button h1Button = chip("H1", () -> applyHeading(1), false);
        Button h2Button = chip("H2", () -> applyHeading(2), false);
        Button h3Button = chip("H3", () -> applyHeading(3), false);
    tools.addView(h1Button, chipParams());
    tools.addView(h2Button, chipParams());
    tools.addView(h3Button, chipParams());
    tools.addView(chip("BODY", () -> applyHeading(0)), chipParams());
    Button bulletButton = chip("• LIST", this::toggleBullet, false);
    tools.addView(bulletButton, chipParams());
    tools.addView(chip("LEFT", () -> applyAlignment(Layout.Alignment.ALIGN_NORMAL)), chipParams());
    tools.addView(chip("CENTER", () -> applyAlignment(Layout.Alignment.ALIGN_CENTER)),
        chipParams());
    tools.addView(chip("RIGHT", () -> applyAlignment(Layout.Alignment.ALIGN_OPPOSITE)),
        chipParams());
    tools.addView(chip("CLEAR", this::clearFormatting), chipParams());
    tools.addView(chip(KbControls.label(KbControls.FIND, "FIND"), this::showFind), chipParams());
    return tools;
  }

  private LinearLayout buildCodeTools() {
    LinearLayout tools = new LinearLayout(activity);
    tools.setOrientation(LinearLayout.HORIZONTAL);
    tools.addView(chip(KbControls.label(KbControls.UNDO, "UNDO"), this::undo), chipParams());
    tools.addView(chip(KbControls.label(KbControls.REDO, "REDO"), this::redo), chipParams());
    tools.addView(chip(KbControls.label(KbControls.INDENT, "INDENT"), () -> indent(false)), chipParams());
    tools.addView(chip(KbControls.label(KbControls.OUTDENT, "OUTDENT"), () -> indent(true)), chipParams());
    tools.addView(chip(KbControls.label(KbControls.COMMENT, "COMMENT"), this::toggleComment), chipParams());
    tools.addView(chip(KbControls.label(KbControls.FIND, "FIND"), this::showFind), chipParams());
    Button wrapButton = chip(KbControls.label(KbControls.WRAP, "WRAP"), this::toggleWrap);
    tools.addView(wrapButton, chipParams());
    tools.addView(chip(KbControls.label(KbControls.LANGUAGE, "LANGUAGE"), this::chooseLanguage), chipParams());
    return tools;
  }

  private LinearLayout buildFindBar() {
    LinearLayout bar = new LinearLayout(activity);
    bar.setOrientation(LinearLayout.VERTICAL);
    bar.setBackground(panel(SURFACE, BORDER, 7));
    bar.setPadding(dp(4), dp(3), dp(4), dp(3));
    bar.setVisibility(View.GONE);

    LinearLayout first = new LinearLayout(activity);
    first.setGravity(Gravity.CENTER_VERTICAL);
    findInput = new EditText(activity);
    findInput.setHint("Find text");
    findInput.setHintTextColor(MUTED);
    findInput.setTextColor(TEXT);
    findInput.setTextSize(11);
    findInput.setSingleLine(true);
    findInput.setBackground(panel(SURFACE_ALT, BORDER, 5));
    findInput.setPadding(dp(7), 0, dp(7), 0);
    findInput.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
      @Override public void afterTextChanged(Editable text) {
        updateFindCount();
      }
    });
    first.addView(findInput, new LinearLayout.LayoutParams(0, dp(36), 1));
    findCount = label("", 9, MUTED);
    findCount.setPadding(dp(6), 0, dp(6), 0);
    first.addView(findCount);
    first.addView(chip("×", this::hideFind), new LinearLayout.LayoutParams(dp(32), dp(36)));
    bar.addView(first);

    LinearLayout second = new LinearLayout(activity);
    second.setGravity(Gravity.CENTER_VERTICAL);
    replaceInput = new EditText(activity);
    replaceInput.setHint("Replace with");
    replaceInput.setHintTextColor(MUTED);
    replaceInput.setTextColor(TEXT);
    replaceInput.setTextSize(11);
    replaceInput.setSingleLine(true);
    replaceInput.setBackground(panel(SURFACE_ALT, BORDER, 5));
    replaceInput.setPadding(dp(7), 0, dp(7), 0);
    second.addView(replaceInput, new LinearLayout.LayoutParams(0, dp(36), 1));
    second.addView(chip("PREV", () -> findNext(false)),
        new LinearLayout.LayoutParams(dp(46), dp(32)));
    second.addView(chip("NEXT", () -> findNext(true)),
        new LinearLayout.LayoutParams(dp(46), dp(32)));
    second.addView(chip("REPLACE", this::replaceCurrent),
        new LinearLayout.LayoutParams(dp(62), dp(32)));
    second.addView(chip("ALL", this::replaceAll),
        new LinearLayout.LayoutParams(dp(40), dp(32)));
    bar.addView(second);
    return bar;
  }

  // ------------------------------------------------------------------ files

  private void openFile() {
    filesPicker(false);
  }

  private void filesPicker(boolean saving){
    try{
      String version=host.moduleVersion("mod8");
      if(version==null||version.isEmpty()||!pickerSupported(version)){
        localDocuments(saving);
        return;
      }
      Intent intent=new Intent().setClassName(activity,"in.otrail.ModuleActivity").putExtra("id","mod8")
          .putExtra("tpPicker",saving?"save":"open").putExtra("filename",saving?suggestedName():"");
      activity.startActivityForResult(intent,saving?CREATE:OPEN);
    }catch(Exception e){alert("Cannot open FILES",message(e),null);}
  }
  private void localDocuments(boolean saving){
    File directory=new File(host.privateDirectory(),"notes");
    if(!directory.isDirectory()&&!directory.mkdirs()){alert("TP files","Cannot create document folder",null);return;}
    File[] files=directory.listFiles(File::isFile);
    if(files==null){alert("TP files","Cannot read document folder",null);return;}
    java.util.Arrays.sort(files,(a,b)->a.getName().compareToIgnoreCase(b.getName()));
    if(saving){
      EditText name=new EditText(activity);name.setSingleLine(true);name.setShowSoftInputOnFocus(!landscape());
      name.setText(suggestedName());
      AlertDialog dialog=new AlertDialog.Builder(activity).setTitle("Save in TP files").setView(name)
          .setMessage("Activate FILES 1.3.0 or later for phone, Debian and SFTP folders.")
          .setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
      dialog.setOnShowListener(e->dialog.getButton(-1).setOnClickListener(v->{
        String leaf=name.getText().toString().trim();
        if(leaf.isEmpty()||leaf.equals(".")||leaf.equals("..")||leaf.contains("/")||leaf.indexOf(0)>=0){name.setError("Enter a filename");return;}
        File target=new File(directory,leaf);
        if(target.isDirectory()){name.setError("Choose a file");return;}
        dialog.dismiss();
        if(target.exists())new AlertDialog.Builder(activity).setMessage("Replace "+leaf+"?").setNegativeButton("Cancel",null)
            .setPositiveButton("Replace",(d,w)->doSave(Uri.fromFile(target))).show();
        else doSave(Uri.fromFile(target));
      }));dialog.show();
    }else if(files.length==0)alert("TP files","No saved files here yet. Activate FILES 1.3.0 or later for phone, Debian and SFTP folders.",null);
    else{
      String[] names=new String[files.length];for(int i=0;i<files.length;i++)names[i]=files[i].getName();
      chooser("Open from TP files",names,i->load(Uri.fromFile(files[i]),names[i],null,null));
    }
  }

  private static boolean pickerSupported(String value){
    String[] parts=value.split("\\.");
    return parts.length>=2 && (Integer.parseInt(parts[0])>1 || Integer.parseInt(parts[0])==1 && Integer.parseInt(parts[1])>=3);
  }

  private void quickNote() {
    if(activity==null)return;
    List<Recent> saved=new ArrayList<>(recents);
    String[] labels=new String[saved.size()+2];
    labels[0]="New note";labels[1]="Open another file…";
    for(int i=0;i<saved.size();i++)labels[i+2]=saved.get(i).name;
    chooser("Quick note",labels,index->{
      if(index==1){openFile();return;}
      if(index>=2){Recent r=saved.get(index-2);load(Uri.parse(r.uri),r.name,r.mode,r.language);return;}
      java.io.File directory=new java.io.File(host.privateDirectory(),"notes");
      try{
        if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Cannot create notes folder");
        java.io.File file=java.io.File.createTempFile("Note-"+new SimpleDateFormat("yyyyMMdd-HHmm",Locale.US).format(new Date())+"-", ".txt",directory);
        enterEditor(Uri.fromFile(file),file.getName(),"code","PLAIN","");
        input.requestFocus();
      }catch(IOException ex){alert("Cannot create note",message(ex),null);}
    });
  }

  private void newDocx() {
    try {
      docx = DocxDocument.empty();
      enterEditor(null, "Untitled.docx", "docx", "", DocxDocument.spansFor(docx.blocks(), sp(15)));
      editRevision++; dirty = true;
      updateDirty();
      setStatus("New document · not saved yet", AMBER);
    } catch (Exception error) {
      alert("Could not create document", message(error), null);
    }
  }

  private void newSource() {
    final String[] values = SourceHighlighter.languages();
    String[] labels = new String[values.length];
    for (int index = 0; index < values.length; index++) labels[index] = SourceHighlighter.label(values[index]);
    chooser("New source file", labels, index -> {
      String chosen = "AUTO".equals(values[index]) ? "PLAIN" : values[index];
      enterEditor(null, "Untitled" + extension(chosen), "code", chosen, "");
      editRevision++; dirty = true;
      updateDirty();
      setStatus("New source file · not saved yet", AMBER);
    });
  }

  private void load(final Uri uri, final String knownName, final String forcedMode,
      final String forcedLanguage) {
    final String name = knownName != null && !knownName.isEmpty() ? knownName : queryName(uri, "file");
    String lower = name.toLowerCase(Locale.US);
    if (lower.endsWith(".doc")) {
      alert("Legacy Word format", "Old binary .doc files are not supported. Save the file as "
          + ".docx in Word or another editor, then open it here.", null);
      return;
    }
    final boolean isDocx = "docx".equals(forcedMode) || lower.endsWith(".docx");
    final ContentResolver resolver = activity.getContentResolver();
    final Context fileContext=activity.getApplicationContext();
    final float docBasePx = sp(15);
    setStatus("Opening " + name + "…", AMBER);
    new Thread(() -> {
      try {
        int limit=isDocx?MAX_DOCX:MAX_TEXT;
        byte[] bytes=in.otrail.extensions.files.EditorStorage.remote(uri)?in.otrail.extensions.files.EditorStorage.read(fileContext,uri,limit):readAll(resolver,uri,limit);
        if (isDocx) {
          final DocxDocument document = DocxDocument.load(new ByteArrayInputStream(bytes));
          final SpannableStringBuilder spans = DocxDocument.spansFor(document.blocks(), docBasePx);
          ui(() -> {
            if (activity == null || input == null) return;
            docx = document;
            enterEditor(uri, name, "docx", "", spans);
            setStatus("Opened " + name, GREEN);
          });
        } else {
          final String text = decode(bytes);
          final String detected = forcedLanguage != null && !forcedLanguage.isEmpty()
              && !"AUTO".equals(forcedLanguage)
              ? forcedLanguage : SourceHighlighter.detect(name, text);
          ui(() -> {
            if (activity == null || input == null) return;
            enterEditor(uri, name, "code", detected, text);
            setStatus("Opened " + name, GREEN);
          });
        }
      } catch (Exception error) {
        ui(() -> {
          if (activity == null) return;
          setStatus("Open failed", RED);
          alert("Could not open " + name, message(error), null);
        });
      }
    }, "docs-open").start();
  }

  private static byte[] readAll(ContentResolver resolver, Uri uri, int limit) throws IOException {
    try (InputStream inputStream = resolver.openInputStream(uri)) {
      if (inputStream == null) throw new IOException("The provider refused read access");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int total = 0;
      int read;
      while ((read = inputStream.read(buffer)) != -1) {
        total += read;
        if (total > limit) {
          throw new IOException("File is larger than " + (limit / (1024 * 1024)) + " MB");
        }
        out.write(buffer, 0, read);
      }
      return out.toByteArray();
    }
  }

  private static String decode(byte[] bytes) throws IOException {
    int sample = Math.min(bytes.length, 8192);
    for (int index = 0; index < sample; index++) {
      if (bytes[index] == 0) {
        throw new IOException("This looks like a binary file, not source or text.");
      }
    }
    String text = new String(bytes, "UTF-8");
    if (text.startsWith("\ufeff")) text = text.substring(1);
    return text;
  }

  private void enterEditor(Uri uri, String name, String newMode, String newLanguage,
      CharSequence content) {
    if ("code".equals(newMode)) docx = null;
    uriString = uri == null ? null : uri.toString();
    displayName = name == null || name.isEmpty() ? "Untitled" : name;
    setMode(newMode, newLanguage);
    loading = true;
    if (content instanceof Spanned) {
      input.setText(new SpannableStringBuilder(content), TextView.BufferType.SPANNABLE);
    } else {
      input.setText(content == null ? "" : content.toString());
    }
    loading = false;
    undoStack.clear();
    redoStack.clear();
    lastPushed = null;
    pushState();
    dirty = uri == null;
    updateDirty();
    updateStatus();
    updateGutter();
    refreshFormatButtons();
    hideFind();
    show(editorScreen);
    input.setSelection(openAtEnd ? input.getText().length() : 0);
    openAtEnd = false;
    input.requestFocus();
    if ("code".equals(newMode)) scheduleHighlight(0);
    if (uriString != null) addRecent(uriString, displayName, newMode,
        "code".equals(newMode) ? language : "");
  }

  private void execute(String command) {
    if (input == null || activity == null) return;
    if (KbControls.UNDO.equals(command)) { undo(); return; }
    if (KbControls.REDO.equals(command)) { redo(); return; }
    if (KbControls.INDENT.equals(command)) { indent(false); return; }
    if (KbControls.OUTDENT.equals(command)) { indent(true); return; }
    if (KbControls.COMMENT.equals(command)) { toggleComment(); return; }
    if (KbControls.FIND.equals(command)) { showFind(); return; }
    if (KbControls.WRAP.equals(command)) { toggleWrap(); return; }
    if (KbControls.LANGUAGE.equals(command)) { chooseLanguage(); return; }
    if (KbControls.SAVE.equals(command)) { save(false); return; }
    if (KbControls.SAVE_AS.equals(command)) { save(true); return; }
    if (KbControls.NEW_DOCX.equals(command)) { newDocx(); return; }
    if (KbControls.NEW_FILE.equals(command)) { newDocx(); return; }
    if (KbControls.NEW_SOURCE.equals(command)) { newSource(); return; }
    if (KbControls.OPEN_FILE.equals(command)) { openFile(); return; }
    if (KbControls.QUICK_NOTE.equals(command)) { quickNote(); return; }
    toast("Unknown command " + command);
  }

  private void setMode(String newMode, String newLanguage) {
    mode = newMode;
    language = newLanguage == null || newLanguage.isEmpty() ? "PLAIN" : newLanguage;
    boolean document = "docx".equals(mode);
    badge.setText(document ? "DOCX" : "CODE · " + SourceHighlighter.label(language));
    docTools.setVisibility(document ? View.VISIBLE : View.GONE);
    codeTools.setVisibility(document ? View.GONE : View.VISIBLE);
    gutterScroll.setVisibility(document ? View.GONE : View.VISIBLE);
    input.setInputType(document
        ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    if (document) {
      input.setTextSize(15);
      input.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL));
      input.setHorizontallyScrolling(false);
    } else {
      input.setTextSize(14);
      input.setTypeface(Typeface.MONOSPACE);
      input.setHorizontallyScrolling(!wrap);
    }
    editorAppearance();
    findBar.setVisibility(View.GONE);
  }

  private void save(boolean saveAs) {
    if (activity == null || input == null) return;
    if (saveAs || uriString == null
        || in.otrail.extensions.files.EditorStorage.drive(Uri.parse(uriString))) {
      filesPicker(true);
      return;
    }
    doSave(Uri.parse(uriString));
  }

  private void doSave(final Uri uri) {
    final byte[] data;
    try {
      data = buildBytes();
    } catch (Exception error) {
      alert("Could not build the file", message(error), null);
      return;
    }
    final long savedRevision=editRevision;
    final String savedMode = mode;
    final String savedLanguage = language;
    final ContentResolver resolver = activity.getContentResolver();
    final Context fileContext=activity.getApplicationContext();
    final boolean text = !"docx".equals(mode);
    busy = true;
    setStatus("Saving…", AMBER);
    new Thread(() -> {
      try {
        if("file".equals(uri.getScheme()) || in.otrail.extensions.files.EditorStorage.remote(uri))
          in.otrail.extensions.files.EditorStorage.write(fileContext,uri,data);
        else try(OutputStream out=openForWrite(resolver,uri,text)){out.write(data);out.flush();}
        ui(() -> {
          if (activity == null) return;
          busy = false;
          uriString = uri.toString();
          displayName = queryName(uri, displayName);
          dirty = editRevision!=savedRevision;
          updateDirty();
          updateStatus();
          setStatus("Saved · " + new SimpleDateFormat("HH:mm", Locale.US).format(new Date()),
              GREEN);
          addRecent(uriString, displayName, savedMode,
              "code".equals(savedMode) ? savedLanguage : "");
        });
      } catch (Exception error) {
        ui(() -> {
          if (activity == null) return;
          busy = false;
          setStatus("Save failed", RED);
          alert("Could not save " + displayName, message(error), null);
        });
      }
    }, "docs-save").start();
  }

  private byte[] buildBytes() throws Exception {
    if ("docx".equals(mode)) {
      if (docx == null) docx = DocxDocument.empty();
      List<DocxDocument.Block> blocks = DocxDocument.blocksFrom(input.getText());
      return docx.save(blocks);
    }
    return input.getText().toString().getBytes("UTF-8");
  }

  private static OutputStream openForWrite(ContentResolver resolver, Uri uri, boolean text)
      throws IOException {
    if (text) {
      try {
        OutputStream out = resolver.openOutputStream(uri, "wt");
        if (out != null) return out;
      } catch (Exception ignored) {
        // Fall through to a plain write; many providers truncate on "w" too.
      }
    }
    OutputStream out = resolver.openOutputStream(uri, "w");
    if (out == null) out = resolver.openOutputStream(uri);
    if (out == null) throw new IOException("The provider refused write access");
    return out;
  }

  @Override public void activityResult(int request, int result, Intent data) {
    if(request==PROJECT){
      if(result==Activity.RESULT_OK&&data!=null&&projectTree!=null){
        String ref=data.getStringExtra("tpProject");
        if(ref!=null&&!ref.isEmpty())projectTree.setRoot(ref);
      }
      return;
    }
    if((request!=OPEN&&request!=CREATE)||result!=Activity.RESULT_OK||data==null)return;
    String selected=data.getStringExtra("tpFile");
    if(selected==null)return;
    Uri uri=Uri.parse(selected);
    if(!"file".equals(uri.getScheme())&&!in.otrail.extensions.files.EditorStorage.remote(uri))return;
    if(request==OPEN) load(uri,uri.getLastPathSegment(),null,null);
    else doSave(uri);
  }

  private String suggestedName() {
    String name = displayName == null || displayName.isEmpty() ? "Untitled" : displayName;
    if ("docx".equals(mode)) {
      return name.toLowerCase(Locale.US).endsWith(".docx") ? name
          : name.replaceAll("\\.[^.]*$", "") + ".docx";
    }
    if (name.contains(".")) return name;
    return name + extension(language);
  }

  private static String mimeFor(String name, String language, String mode) {
    if ("docx".equals(mode)) {
      return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    }
    if ("JSON".equals(language)) return "application/json";
    if ("XML".equals(language)) return "text/xml";
    if ("MARKDOWN".equals(language)) return "text/markdown";
    if ("JAVASCRIPT".equals(language)) return "text/javascript";
    return "text/plain";
  }

  private static String extension(String language) {
    if ("JAVA".equals(language)) return ".java";
    if ("KOTLIN".equals(language)) return ".kt";
    if ("PYTHON".equals(language)) return ".py";
    if ("JAVASCRIPT".equals(language)) return ".js";
    if ("TYPESCRIPT".equals(language)) return ".ts";
    if ("JSON".equals(language)) return ".json";
    if ("XML".equals(language)) return ".xml";
    if ("C".equals(language)) return ".c";
    if ("SHELL".equals(language)) return ".sh";
    if ("SQL".equals(language)) return ".sql";
    if ("MARKDOWN".equals(language)) return ".md";
    return ".txt";
  }

  private String queryName(Uri uri, String fallback) {
    if (uri == null || activity == null) return fallback;
    if("file".equals(uri.getScheme())||in.otrail.extensions.files.EditorStorage.remote(uri))return uri.getLastPathSegment();
    try (Cursor cursor = activity.getContentResolver().query(uri,
        new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) {
        int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
        if (column >= 0) {
          String name = cursor.getString(column);
          if (name != null && !name.isEmpty()) return name;
        }
      }
    } catch (Exception ignored) {
      // Fall back to the last path segment.
    }
    String segment = uri.getLastPathSegment();
    return segment == null || segment.isEmpty() ? fallback : segment;
  }

  // ------------------------------------------------------------------ documents

  private void toggleStyle(int style) {
    if (!"docx".equals(mode)) return;
    int[] range = selectionOrNotify();
    if (range == null) return;
    int start = range[0];
    int end = range[1];
    pushState();
    Spannable text = input.getText();
    boolean all = isCoveredByStyle(text, start, end, style);
    List<StyleSpan> spans = new ArrayList<>();
    Collections.addAll(spans, text.getSpans(start, end, StyleSpan.class));
    for (StyleSpan span : spans) {
      int spanStart = text.getSpanStart(span);
      int spanEnd = text.getSpanEnd(span);
      if ((span.getStyle() & style) == 0 || spanEnd <= start || spanStart >= end) continue;
      text.removeSpan(span);
      int rest = span.getStyle() & ~style;
      if (rest != 0 && spanEnd > spanStart) {
        text.setSpan(new StyleSpan(rest), spanStart, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }
    }
    if (!all) text.setSpan(new StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    afterFormat();
  }

  private void toggleUnderline() {
    if (!"docx".equals(mode)) return;
    int[] range = selectionOrNotify();
    if (range == null) return;
    int start = range[0];
    int end = range[1];
    pushState();
    Spannable text = input.getText();
    boolean all = true;
    int covered = start;
    List<UnderlineSpan> spans = new ArrayList<>();
    Collections.addAll(spans, text.getSpans(start, end, UnderlineSpan.class));
    Collections.sort(spans, (left, right) ->
        Integer.compare(text.getSpanStart(left), text.getSpanStart(right)));
    List<int[]> ranges = new ArrayList<>();
    for (UnderlineSpan span : spans) {
      int spanStart = text.getSpanStart(span);
      int spanEnd = text.getSpanEnd(span);
      if (spanEnd > start && spanStart < end) {
        ranges.add(new int[] {Math.max(start, spanStart), Math.min(end, spanEnd)});
      }
      if (spanStart <= start && spanEnd >= end) all = true;
    }
    Collections.sort(ranges, (left, right) -> Integer.compare(left[0], right[0]));
    for (int[] item : ranges) {
      if (item[0] > covered) break;
      covered = Math.max(covered, item[1]);
    }
    all = covered >= end;
    if (all) {
      for (UnderlineSpan span : spans) text.removeSpan(span);
    } else {
      for (UnderlineSpan span : spans) {
        if (text.getSpanEnd(span) > start && text.getSpanStart(span) < end) text.removeSpan(span);
      }
      text.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    afterFormat();
  }

  private void applyHeading(int level) {
    if (!"docx".equals(mode)) return;
    int[] range = paragraphRange();
    if (range == null) return;
    int start = range[0];
    int end = range[1];
    pushState();
    Spannable text = input.getText();
    int current = headingAt(text, start, end);
    DocxSpans.Heading[] headings = text.getSpans(start, end, DocxSpans.Heading.class);
    for (DocxSpans.Heading heading : headings) {
      if (text.getSpanEnd(heading) > start && text.getSpanStart(heading) < end) {
        text.removeSpan(heading);
      }
    }
    int target = level == current ? 0 : level;
    if (target > 0 && end > start) {
      text.setSpan(new DocxSpans.Heading(target, input.getTextSize()), start, end,
          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    afterFormat();
  }

  private void toggleBullet() {
    if (!"docx".equals(mode)) return;
    int[] range = paragraphRange();
    if (range == null) return;
    int start = range[0];
    int end = range[1];
    pushState();
    Spannable text = input.getText();
    BulletSpan[] bullets = text.getSpans(start, end, BulletSpan.class);
    boolean all = hasParagraphSpan(text, start, end, BulletSpan.class);
    for (BulletSpan bullet : bullets) {
      if (text.getSpanEnd(bullet) > start && text.getSpanStart(bullet) < end) {
        text.removeSpan(bullet);
      }
    }
    if (!all && end > start) {
      text.setSpan(new BulletSpan(18, ACCENT), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    afterFormat();
  }

  private void applyAlignment(Layout.Alignment alignment) {
    if (!"docx".equals(mode)) return;
    int[] range = paragraphRange();
    if (range == null) return;
    int start = range[0];
    int end = range[1];
    pushState();
    Spannable text = input.getText();
    AlignmentSpan[] spans = text.getSpans(start, end, AlignmentSpan.class);
    boolean same = false;
    for (AlignmentSpan span : spans) {
      if (text.getSpanEnd(span) <= start || text.getSpanStart(span) >= end) continue;
      same = same || span.getAlignment() == alignment;
      text.removeSpan(span);
    }
    if (!same && end > start) {
      text.setSpan(new AlignmentSpan.Standard(alignment == Layout.Alignment.ALIGN_NORMAL
          ? Layout.Alignment.ALIGN_NORMAL : alignment), start, end,
          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    afterFormat();
  }

  private void clearFormatting() {
    int[] range = selectionOrNotify();
    if (range == null) return;
    int start = range[0];
    int end = range[1];
    if ("docx".equals(mode)) {
      int[] paragraph = paragraphRange();
      if (paragraph != null) {
        start = paragraph[0];
        end = paragraph[1];
      }
    }
    pushState();
    Spannable text = input.getText();
    removeIntersecting(text, start, end, StyleSpan.class);
    removeIntersecting(text, start, end, UnderlineSpan.class);
    removeIntersecting(text, start, end, DocxSpans.Color.class);
    removeIntersecting(text, start, end, DocxSpans.Heading.class);
    removeIntersecting(text, start, end, BulletSpan.class);
    removeIntersecting(text, start, end, DocxSpans.Justify.class);
    removeIntersecting(text, start, end, AlignmentSpan.class);
    afterFormat();
  }

  private static <T> void removeIntersecting(Spannable text, int start, int end, Class<T> type) {
    for (T span : text.getSpans(start, end, type)) {
      if (text.getSpanEnd(span) > start && text.getSpanStart(span) < end) text.removeSpan(span);
    }
  }

  private void afterFormat() {
    editRevision++; dirty = true;
    updateDirty();
    updateStatus();
    refreshFormatButtons();
    scheduleSnapshot();
  }

  private void refreshFormatButtons() {
    if (input == null || !"docx".equals(mode)) return;
  }

  private static void tint(Button button, boolean active) {
    if (button == null) return;
    button.setTextColor(active ? ACCENT : TEXT);
    button.setTypeface(Typeface.create(Typeface.MONOSPACE,
        active ? Typeface.BOLD : Typeface.NORMAL));
  }

  private Spannable text() {
    return input.getText();
  }

  private int[] selectionOrNotify() {
    int start = Math.min(input.getSelectionStart(), input.getSelectionEnd());
    int end = Math.max(input.getSelectionStart(), input.getSelectionEnd());
    if (start < 0 || end > input.getText().length()) return null;
    if (start == end) {
      toast("Select text first");
      return null;
    }
    return new int[] {start, end};
  }

  private int[] paragraphRange() {
    if (input == null) return null;
    int start = Math.min(input.getSelectionStart(), input.getSelectionEnd());
    int end = Math.max(input.getSelectionStart(), input.getSelectionEnd());
    if (start < 0) start = 0;
    if (end < start) end = start;
    String value = input.getText().toString();
    int from = value.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
    int to = value.indexOf('\n', end);
    if (to < 0) to = value.length();
    if (from == to) {
      toast("Put the cursor in a paragraph first");
      return null;
    }
    return new int[] {from, to};
  }

  private static boolean isCoveredByStyle(Spannable text, int start, int end, int style) {
    if (start >= end) return false;
    int covered = start;
    List<int[]> ranges = new ArrayList<>();
    for (StyleSpan span : text.getSpans(start, end, StyleSpan.class)) {
      if ((span.getStyle() & style) == 0) continue;
      int from = text.getSpanStart(span);
      int to = text.getSpanEnd(span);
      if (to > start && from < end) {
        ranges.add(new int[] {Math.max(start, from), Math.min(end, to)});
      }
    }
    Collections.sort(ranges, (left, right) -> Integer.compare(left[0], right[0]));
    for (int[] range : ranges) {
      if (range[0] > covered) break;
      covered = Math.max(covered, range[1]);
    }
    return covered >= end;
  }

  private static int headingAt(Spannable text, int start, int end) {
    int level = 0;
    for (DocxSpans.Heading span : text.getSpans(start, end, DocxSpans.Heading.class)) {
      if (text.getSpanStart(span) < end && text.getSpanEnd(span) > start) {
        level = level == 0 ? span.level : Math.min(level, span.level);
      }
    }
    return level;
  }

  private static <T> boolean isCoveredBy(Spannable text, int start, int end, Class<T> type) {
    if (start >= end) return false;
    for (T span : text.getSpans(start, end, type)) {
      if (text.getSpanStart(span) <= start && text.getSpanEnd(span) >= end) return true;
    }
    return false;
  }

  private static <T> boolean hasParagraphSpan(Spannable text, int start, int end, Class<T> type) {
    for (T span : text.getSpans(start, end, type)) {
      if (text.getSpanStart(span) < end && text.getSpanEnd(span) > start) return true;
    }
    return false;
  }

  // ------------------------------------------------------------------ source editing

  private void indent(boolean outdent) {
    if (input == null) return;
    int start = Math.min(input.getSelectionStart(), input.getSelectionEnd());
    int end = Math.max(input.getSelectionStart(), input.getSelectionEnd());
    String value = input.getText().toString();
    int from = value.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
    int to = value.indexOf('\n', end);
    if (to < 0) to = value.length();
    if (end > start && value.charAt(end - 1) == '\n') to = Math.max(from, end - 1);
    String block = value.substring(from, to);
    String[] lines = block.split("\n", -1);
    StringBuilder replacement = new StringBuilder(block.length() + lines.length * 4);
    for (int index = 0; index < lines.length; index++) {
      String line = lines[index];
      if (outdent) {
        if (line.startsWith("\t")) line = line.substring(1);
        else {
          int remove = 0;
          while (remove < 4 && remove < line.length() && line.charAt(remove) == ' ') remove++;
          line = line.substring(remove);
        }
      } else if (!line.isEmpty() || index < lines.length - 1) {
        line = "    " + line;
      }
      if (index > 0) replacement.append('\n');
      replacement.append(line);
    }
    pushState();
    input.getText().replace(from, to, replacement.toString());
    input.setSelection(from, from + replacement.length());
  }

  private void toggleComment() {
    if (input == null || "docx".equals(mode)) return;
    String token = commentToken(language);
    if (token == null) {
      toast("This language has no line comment");
      return;
    }
    int start = Math.min(input.getSelectionStart(), input.getSelectionEnd());
    int end = Math.max(input.getSelectionStart(), input.getSelectionEnd());
    String value = input.getText().toString();
    int from = value.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
    int to = value.indexOf('\n', end);
    if (to < 0) to = value.length();
    String block = value.substring(from, to);
    String[] lines = block.split("\n", -1);
    boolean all = true;
    for (String line : lines) {
      String trimmed = line.trim();
      if (!trimmed.isEmpty() && !trimmed.startsWith(token)) all = false;
    }
    StringBuilder replacement = new StringBuilder(block.length() + lines.length * (token.length() + 1));
    for (int index = 0; index < lines.length; index++) {
      String line = lines[index];
      int indent = 0;
      while (indent < line.length() && (line.charAt(indent) == ' ' || line.charAt(indent) == '\t')) {
        indent++;
      }
      if (all) {
        String rest = line.substring(indent);
        if (rest.startsWith(token)) {
          rest = rest.substring(token.length());
          if (rest.startsWith(" ")) rest = rest.substring(1);
        }
        line = line.substring(0, indent) + rest;
      } else if (!line.trim().isEmpty()) {
        line = line.substring(0, indent) + token + " " + line.substring(indent);
      }
      if (index > 0) replacement.append('\n');
      replacement.append(line);
    }
    pushState();
    input.getText().replace(from, to, replacement.toString());
  }

  private static String commentToken(String language) {
    if ("JAVA".equals(language) || "KOTLIN".equals(language) || "JAVASCRIPT".equals(language)
        || "TYPESCRIPT".equals(language) || "C".equals(language)) return "//";
    if ("PYTHON".equals(language) || "SHELL".equals(language)) return "#";
    if ("SQL".equals(language)) return "--";
    return null;
  }

  private void toggleWrap() {
    wrap = !wrap;
    if ("code".equals(mode)) input.setHorizontallyScrolling(!wrap);
    // The WRAP chip follows the state when the row is built; the Ctrl+W key runs the same action.
    updateStatus();
  }

  private void chooseLanguage() {
    final String[] values = SourceHighlighter.languages();
    String[] labels = new String[values.length];
    for (int index = 0; index < values.length; index++) {
      labels[index] = SourceHighlighter.label(values[index]);
    }
    chooser("Syntax language", labels, index -> {
      String chosen = values[index];
      if ("AUTO".equals(chosen)) {
        language = SourceHighlighter.detect(displayName, input.getText().toString());
      } else {
        language = chosen;
      }
      badge.setText("CODE · " + SourceHighlighter.label(language));
      scheduleHighlight(0);
      updateStatus();
    });
  }

  // ------------------------------------------------------------------ undo / redo

  private void scheduleSnapshot() {
    main.removeCallbacks(snapshotTask == null ? noop : snapshotTask);
    snapshotTask = this::pushState;
    main.postDelayed(snapshotTask, 800);
  }

  private static final Runnable noop = () -> {};

  private void flushSnapshot() {
    main.removeCallbacks(snapshotTask == null ? noop : snapshotTask);
    pushState();
  }

  private void pushState() {
    if (input == null) return;
    SpannableStringBuilder copy = new SpannableStringBuilder(input.getText());
    if (lastPushed != null && sameContent(lastPushed, copy)) return;
    undoStack.add(copy);
    while (undoStack.size() > 60) undoStack.remove(0);
    lastPushed = copy;
    redoStack.clear();
  }

  private void undo() {
    if (input == null) return;
    flushSnapshot();
    if (undoStack.size() <= 1) {
      toast("Nothing to undo");
      return;
    }
    SpannableStringBuilder current = undoStack.remove(undoStack.size() - 1);
    redoStack.add(current);
    restore(undoStack.get(undoStack.size() - 1));
  }

  private void redo() {
    if (input == null || redoStack.isEmpty()) {
      toast("Nothing to redo");
      return;
    }
    SpannableStringBuilder state = redoStack.remove(redoStack.size() - 1);
    undoStack.add(state);
    restore(state);
  }

  private void restore(SpannableStringBuilder state) {
    restoring = true;
    int start = Math.min(input.getSelectionStart(), state.length());
    int end = Math.min(input.getSelectionEnd(), state.length());
    input.setText(new SpannableStringBuilder(state), TextView.BufferType.SPANNABLE);
    try {
      input.setSelection(Math.max(0, start), Math.max(0, end));
    } catch (Exception ignored) {
      // Selection is cosmetic; the restored text is what matters.
    }
    restoring = false;
    lastPushed = state;
    editRevision++; dirty = true;
    updateDirty();
    updateStatus();
    if ("code".equals(mode)) {
      scheduleHighlight(0);
      updateGutter();
    }
    refreshFormatButtons();
  }

  private static boolean sameContent(CharSequence left, CharSequence right) {
    if (!left.toString().equals(right.toString())) return false;
    return signature(left).equals(signature(right));
  }

  private static String signature(CharSequence content) {
    if (!(content instanceof Spanned)) return "";
    Spanned text = (Spanned) content;
    List<String> parts = new ArrayList<>();
    for (Object object : text.getSpans(0, text.length(), Object.class)) {
      String kind = null;
      if (object instanceof StyleSpan) {
        kind = "style" + ((StyleSpan) object).getStyle();
      } else if (object instanceof UnderlineSpan) {
        kind = "u";
      } else if (object instanceof BulletSpan) {
        kind = "bullet";
      } else if (object instanceof AlignmentSpan) {
        kind = "align" + ((AlignmentSpan) object).getAlignment();
      } else if (object instanceof DocxSpans.Justify) {
        kind = "justify";
      } else if (object instanceof DocxSpans.Heading) {
        kind = "h" + ((DocxSpans.Heading) object).level;
      } else if (object instanceof DocxSpans.Color) {
        kind = "c" + ((DocxSpans.Color) object).color;
      }
      if (kind != null) {
        parts.add(kind + "@" + text.getSpanStart(object) + "-" + text.getSpanEnd(object));
      }
    }
    Collections.sort(parts);
    return parts.toString();
  }

  // ------------------------------------------------------------------ find / replace

  private void showFind() {
    findBar.setVisibility(View.VISIBLE);
    if (findText.isEmpty() && input != null) {
      int start = Math.min(input.getSelectionStart(), input.getSelectionEnd());
      int end = Math.max(input.getSelectionStart(), input.getSelectionEnd());
      if (end > start && !findText.contains("\n")) {
        findInput.setText(input.getText().subSequence(start, end));
        findInput.setSelection(findInput.getText().length());
      }
    }
    findInput.requestFocus();
    updateFindCount();
  }

  private void hideFind() {
    if (findBar == null) return;
    findBar.setVisibility(View.GONE);
    findText = "";
    if (input != null) input.requestFocus();
  }

  private void findNext(boolean forward) {
    String needle = findInput.getText().toString();
    if (needle.isEmpty()) return;
    findText = needle;
    String haystack = input.getText().toString();
    String lower = haystack.toLowerCase(Locale.US);
    String target = needle.toLowerCase(Locale.US);
    int index;
    if (forward) {
      index = lower.indexOf(target, Math.max(input.getSelectionEnd(), 0));
      if (index < 0) index = lower.indexOf(target, 0);
    } else {
      index = lower.lastIndexOf(target, Math.max(0, input.getSelectionStart() - 1));
      if (index < 0) index = lower.lastIndexOf(target);
    }
    if (index < 0) {
      toast("No match for " + needle);
      return;
    }
    input.requestFocus();
    input.setSelection(index, index + needle.length());
    updateFindCount();
  }

  private void updateFindCount() {
    if (findInput == null || findCount == null) return;
    String needle = findInput.getText().toString();
    if (needle.isEmpty()) {
      findCount.setText("");
      return;
    }
    String haystack = input == null ? "" : input.getText().toString().toLowerCase(Locale.US);
    String target = needle.toLowerCase(Locale.US);
    int count = 0;
    int index = 0;
    while ((index = haystack.indexOf(target, index)) >= 0) {
      count++;
      index += Math.max(1, target.length());
      if (count > 5000) break;
    }
    findCount.setText(count + " match" + (count == 1 ? "" : "es"));
  }

  private void replaceCurrent() {
    String needle = findInput.getText().toString();
    if (needle.isEmpty()) return;
    String replacement = replaceInput.getText().toString();
    int start = input.getSelectionStart();
    int end = input.getSelectionEnd();
    if (start >= 0 && end > start && end <= input.getText().length()
        && input.getText().subSequence(start, end).toString().equalsIgnoreCase(needle)) {
      pushState();
      input.getText().replace(start, end, replacement);
      input.setSelection(start + replacement.length());
    }
    findNext(true);
  }

  private void replaceAll() {
    String needle = findInput.getText().toString();
    if (needle.isEmpty()) return;
    String replacement = replaceInput.getText().toString();
    String haystack = input.getText().toString();
    String lower = haystack.toLowerCase(Locale.US);
    String target = needle.toLowerCase(Locale.US);
    StringBuilder out = new StringBuilder(haystack.length());
    int start = 0;
    int index;
    int count = 0;
    while ((index = lower.indexOf(target, start)) >= 0) {
      out.append(haystack, start, index).append(replacement);
      start = index + needle.length();
      count++;
      if (count > 5000) break;
    }
    out.append(haystack.substring(start));
    if (count == 0) {
      toast("No match for " + needle);
      return;
    }
    pushState();
    input.setText(out.toString());
    scheduleHighlight(0);
    editRevision++; dirty = true;
    updateDirty();
    updateStatus();
    toast("Replaced " + count + " match" + (count == 1 ? "" : "es"));
  }

  // ------------------------------------------------------------------ recents

  private void loadRecents() {
    recents.clear();
    try {
      String raw = prefs().getString("recents", "");
      if (!raw.isEmpty()) {
        JSONArray array = new JSONArray(raw);
        for (int index = 0; index < array.length(); index++) {
          JSONObject object = array.getJSONObject(index);
          Recent recent = new Recent();
          recent.uri = object.optString("uri", "");
          recent.name = object.optString("name", "Untitled");
          recent.mode = object.optString("mode", "code");
          recent.language = object.optString("language", "PLAIN");
          recent.time = object.optLong("time", 0);
          if (!recent.uri.isEmpty()) recents.add(recent);
        }
      }
    } catch (Exception ignored) {
      // A corrupt recents list is simply replaced on the next save.
    }
    renderRecents();
  }

  private void addRecent(String uri, String name, String newMode, String newLanguage) {
    for (int index = recents.size() - 1; index >= 0; index--) {
      if (uri.equals(recents.get(index).uri)) recents.remove(index);
    }
    Recent recent = new Recent();
    recent.uri = uri;
    recent.name = name;
    recent.mode = newMode;
    recent.language = newLanguage;
    recent.time = System.currentTimeMillis();
    recents.add(0, recent);
    while (recents.size() > 10) recents.remove(recents.size() - 1);
    saveRecents();
    renderRecents();
  }

  private void saveRecents() {
    try {
      JSONArray array = new JSONArray();
      for (Recent recent : recents) {
        JSONObject object = new JSONObject();
        object.put("uri", recent.uri);
        object.put("name", recent.name);
        object.put("mode", recent.mode);
        object.put("language", recent.language);
        object.put("time", recent.time);
        array.put(object);
      }
      prefs().edit().putString("recents", array.toString()).apply();
    } catch (Exception ignored) {
      // Recents are a convenience only.
    }
  }

  private void clearRecents() {
    recents.clear();
    saveRecents();
    renderRecents();
  }

  private void renderRecents() {
    if (recentsList == null) return;
    recentsList.removeAllViews();
    if (homeEmpty != null) homeEmpty.setVisibility(recents.isEmpty() ? View.VISIBLE : View.GONE);
    for (final Recent recent : recents) {
      LinearLayout row = new LinearLayout(activity);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setBackground(panel(SURFACE, DIVIDER, 7));
      row.setPadding(dp(10), dp(7), dp(4), dp(7));
      LinearLayout text = new LinearLayout(activity);
      text.setOrientation(LinearLayout.VERTICAL);
      TextView name = label(recent.name, 11, TEXT);
      name.setSingleLine(true);
      name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
      text.addView(name);
      String meta = ("docx".equals(recent.mode) ? "DOCX" : "CODE · " + recent.language)
          + " · " + when(recent.time);
      text.addView(label(meta, 8, MUTED));
      row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
      row.addView(chip("×", () -> removeRecent(recent)), new LinearLayout.LayoutParams(dp(32), dp(30)));
      row.setOnClickListener(view -> load(Uri.parse(recent.uri), recent.name, recent.mode,
          recent.language));
      recentsList.addView(row, margin(0, 2, 0, 2));
    }
  }

  private void removeRecent(Recent recent) {
    recents.remove(recent);
    saveRecents();
    renderRecents();
  }

  private SharedPreferences prefs() {
    return activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  private static String when(long time) {
    if (time <= 0) return "—";
    long age = System.currentTimeMillis() - time;
    if (age < 60000) return "just now";
    if (age < 3600000) return (age / 60000) + "m ago";
    if (age < 86400000) return (age / 3600000) + "h ago";
    return new SimpleDateFormat("d MMM", Locale.US).format(new Date(time));
  }

  // ------------------------------------------------------------------ status / menu

  private void updateTitle() {
    if (title == null) return;
    title.setText((displayName == null || displayName.isEmpty() ? "Untitled" : displayName));
    if (dirtyDot != null) dirtyDot.setVisibility(dirty ? View.VISIBLE : View.INVISIBLE);
  }

  private void updateDirty() {
    updateTitle();
  }

  private void updateStatus() {
    if (status == null || input == null) return;
    String value = input.getText().toString();
    int lines = 1;
    for (int index = 0; index < value.length(); index++) {
      if (value.charAt(index) == '\n') lines++;
    }
    if ("docx".equals(mode)) {
      status.setText(countWords(value) + " words · " + lines + " paragraphs · DOCX"
          + (dirty ? " · UNSAVED" : " · saved"));
    } else {
      int position = Math.max(0, Math.min(input.getSelectionStart(), value.length()));
      int line = 1;
      int lineStart = 0;
      for (int index = 0; index < position; index++) {
        if (value.charAt(index) == '\n') {
          line++;
          lineStart = index + 1;
        }
      }
      int column = position - lineStart + 1;
      boolean drive = uriString != null
          && in.otrail.extensions.files.EditorStorage.drive(Uri.parse(uriString));
      status.setText("Ln " + line + ", Col " + column + " · " + lines + " lines · "
          + SourceHighlighter.label(language) + (wrap ? "" : " · no wrap")
          + (drive ? " · Drive (read only)" : "") + (dirty ? " · UNSAVED" : ""));
    }
  }

  private static int countWords(String value) {
    int words = 0;
    boolean inWord = false;
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      if (Character.isWhitespace(character)) {
        inWord = false;
      } else if (!inWord) {
        inWord = true;
        words++;
      }
    }
    return words;
  }

  private void updateGutter() {
    if (gutter == null || input == null) return;
    String value = input.getText().toString();
    int lines = 1;
    for (int index = 0; index < value.length(); index++) {
      if (value.charAt(index) == '\n') lines++;
    }
    StringBuilder numbers = new StringBuilder(lines * 3);
    for (int index = 1; index <= lines; index++) {
      if (index > 1) numbers.append('\n');
      numbers.append(index);
    }
    gutter.setText(numbers.toString());
    int digits = Math.max(2, Integer.toString(lines).length());
    if (gutterScroll != null) {
      gutterScroll.setLayoutParams(new LinearLayout.LayoutParams(dp(10 + digits * 7), -1));
      gutterScroll.scrollTo(0, input.getScrollY());
    }
  }

  private void openMenu() {
    final String[] labels = {"Save as…", "Find & replace", "Document info", "Back to files",
        "Close editor", "Editor and terminal settings", "Toggle left shell / project tree"};
    chooser("TP", labels, index -> {
      if (index == 5) cfg();
      else if (index == 6) {
        if (!landscape()) activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        updatePane();
        setLeftTreeMode(!leftTreeMode);
      }
      else if (index == 0) save(true);
      else if (index == 1) showFind();
      else if (index == 2) documentInfo();
      else if (index == 3) confirmDiscard(this::goHome);
      else confirmDiscard(this::goHome);
    });
  }

  private void documentInfo() {
    String value = input == null ? "" : input.getText().toString();
    StringBuilder body = new StringBuilder();
    body.append("File: ").append(displayName).append('\n');
    body.append("Format: ").append("docx".equals(mode) ? "Word document (.docx)"
        : "Source / text (" + SourceHighlighter.label(language) + ")").append('\n');
    body.append("Where: ").append(uriString == null ? "not saved yet" : uriString).append('\n');
    body.append("Characters: ").append(value.length()).append('\n');
    body.append("Words: ").append(countWords(value)).append('\n');
    body.append("State: ").append(dirty ? "unsaved changes" : "no unsaved changes").append('\n');
    if ("docx".equals(mode) && docx != null) {
      body.append("DOCX parts retained: ").append(docx.partCount()).append('\n');
    }
    body.append("\nLimits: 8 MB DOCX, 2 MB text. Saving a DOCX rewrites its body paragraphs.");
    alert("Document info", body.toString(), null);
  }

  private void confirmBack() {
    confirmDiscard(this::goHome);
  }

  private void goHome() {
    hideFind();
    if (home != null) home.setVisibility(View.VISIBLE);
    if (editorScreen != null) editorScreen.setVisibility(View.GONE);
    renderRecents();
  }

  private void confirmDiscard(Runnable action) {
    if (!dirty) {
      action.run();
      return;
    }
    final AlertDialog[] holder = new AlertDialog[1];
    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    TextView message = label("Discard unsaved changes to " + displayName + "?", 11, TEXT);
    message.setPadding(0, dp(4), 0, dp(10));
    body.addView(message);
    LinearLayout buttons = new LinearLayout(activity);
    buttons.setGravity(Gravity.END);
    Button keep = chip("KEEP EDITING", () -> {
      if (holder[0] != null) holder[0].dismiss();
    });
    keep.setLayoutParams(new LinearLayout.LayoutParams(dp(112), dp(38)));
    Button discard = chip("DISCARD", () -> {
      if (holder[0] != null) holder[0].dismiss();
      action.run();
    });
    discard.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(38)));
    buttons.addView(keep);
    buttons.addView(discard);
    body.addView(buttons);
    holder[0] = darkDialog("Unsaved changes", body);
  }

  private void alert(String heading, String message, Runnable after) {
    final AlertDialog[] holder = new AlertDialog[1];
    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    TextView text = label(message, 11, TEXT);
    text.setLineSpacing(dp(2), 1.08f);
    text.setPadding(0, dp(4), 0, dp(10));
    text.setTextIsSelectable(true);
    body.addView(text);
    Button ok = chip("OK", () -> {
      if (holder[0] != null) holder[0].dismiss();
      if (after != null) after.run();
    });
    ok.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(38)));
    body.addView(ok);
    holder[0] = darkDialog(heading, body);
  }

  private interface Choice {
    void pick(int index);
  }

  private void chooser(String heading, String[] labels, Choice action) {
    final AlertDialog[] holder = new AlertDialog[1];
    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    ScrollView scroll = new ScrollView(activity);
    LinearLayout list = new LinearLayout(activity);
    list.setOrientation(LinearLayout.VERTICAL);
    for (int index = 0; index < labels.length; index++) {
      final int chosen = index;
      Button button = chip(labels[index], () -> {
        if (holder[0] != null) holder[0].dismiss();
        action.pick(chosen);
      });
      button.setGravity(Gravity.CENTER);
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(38));
      params.setMargins(0, dp(1), 0, dp(1));
      list.addView(button, params);
    }
    scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
    body.addView(scroll, new LinearLayout.LayoutParams(-1,
        Math.min(dp(360), dp(38) * labels.length + dp(8))));
    holder[0] = darkDialog(heading, body);
  }

  private AlertDialog darkDialog(String heading, View body) {
    LinearLayout box = new LinearLayout(activity);
    box.setOrientation(LinearLayout.VERTICAL);

    box.setPadding(dp(14), dp(12), dp(14), dp(12));
    if (heading != null && !heading.isEmpty()) {
      TextView text = label(heading, 14, ACCENT);
      text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
      text.setPadding(0, 0, 0, dp(6));
      box.addView(text);
    }
    box.addView(body, new LinearLayout.LayoutParams(-1, -2));
    AlertDialog dialog = new AlertDialog.Builder(activity).setView(box).create();
    dialog.show();
    if (dialog.getWindow() != null) {
      dialog.getWindow().setBackgroundDrawable(in.otrail.AppStyle.popupBackground(activity));
      dialog.getWindow().setDimAmount(0.55f);
    }
    return dialog;
  }

  // ------------------------------------------------------------------ widgets / utils

  private Button chip(String text, Runnable action) {
    return chip(text, action, true);
  }

  /** A chip that carries the Ctrl+shortcut code the same class shows. */
  private Button keyChip(String command, Runnable action) {
    Button button = KbControls.chip(activity, command, action);
    button.setTypeface(Typeface.MONOSPACE);
    return button;
  }

  private Button chip(String text, Runnable action, boolean monospace) {
    NormalizedButton button = new NormalizedButton(activity) {
      @Override protected int backgroundColor() { return SURFACE_ALT; }
      @Override protected int strokeColor() { return BORDER; }
      @Override protected int cornerRadiusDp() { return 6; }
      @Override protected int textColor() { return TEXT; }
    };
    button.setText(text);
    button.applyStyle(in.otrail.UiConfig.STYLE_BUTTON_CHIP);
    if (monospace) button.setTypeface(Typeface.MONOSPACE);
    button.setOnClickListener(view -> action.run());
    return button;
  }

  private TextView label(String text, int size, int color) {
    TextView view = new TextView(activity);
    view.setText(text);
    view.setTextSize(size);
    view.setTextColor(color);
    view.setIncludeFontPadding(false);
    view.setPadding(0, dp(1), 0, dp(1));
    return view;
  }

  private GradientDrawable panel(int color, int stroke, int radiusDp) {
    GradientDrawable background = new GradientDrawable();
    background.setColor(color);
    background.setCornerRadius(dp(radiusDp));
    background.setStroke(dp(1), stroke);
    return background;
  }

  private LinearLayout.LayoutParams chipParams() {
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(32));
    params.setMargins(dp(1), dp(2), dp(1), dp(2));
    return params;
  }

  private LinearLayout.LayoutParams margin(int left, int top, int right, int bottom) {
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
    return params;
  }

  private void show(View target) {
    if (home != null) home.setVisibility(target == home ? View.VISIBLE : View.GONE);
    if (editorScreen != null) {
      editorScreen.setVisibility(target == editorScreen ? View.VISIBLE : View.GONE);
    }
  }

  private void setStatus(String text, int color) {
    if (status == null) return;
    status.setText(text);
    status.setTextColor(color);
  }

  private void scheduleHighlight(long delay) {
    main.removeCallbacks(highlightTask == null ? noop : highlightTask);
    highlightTask = () -> {
      if (activity == null || input == null || !"code".equals(mode)) return;
      SourceHighlighter.apply(input.getText(), language);
    };
    main.postDelayed(highlightTask, delay);
  }

  private void ui(Runnable action) {
    main.post(() -> {
      if (activity != null) action.run();
    });
  }

  private void toast(String message) {
    if (activity == null) return;
    Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
  }

  private int dp(int value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }

  private float sp(float value) {
    return value * activity.getResources().getDisplayMetrics().scaledDensity;
  }

  private static String message(Throwable error) {
    String text = error == null ? null : error.getMessage();
    if (text == null || text.isEmpty()) {
      return error == null ? "Unknown error" : error.getClass().getSimpleName();
    }
    return text;
  }
}
