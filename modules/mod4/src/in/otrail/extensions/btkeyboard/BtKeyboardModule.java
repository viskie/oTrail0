package in.otrail.extensions.btkeyboard;

import in.otrail.extensions.cls.NormalizedButton;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;
import in.otrail.UiConfig;
import in.otrail.modules.ModuleV1;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * In-app Bluetooth HID remote. It replaces the old companion APK and runs the
 * scan, pairing, connection and keyboard/mouse reports directly in the module.
 */
public final class BtKeyboardModule implements ModuleV1 {
  private static final int REQUEST_ACCESS = 401;
  private static final int REQUEST_ENABLE = 402;

  private volatile Activity activity;
  private Host host;
  private BluetoothHidController controller;
  private LinearLayout scanRoot;
  private TextView keyboardConnection, keyboardStatus;
  private ScrollView keyboardScreen;
  private boolean keyboardVisible;
  private boolean keyboardDismissed;
  private boolean wasConnected;
  private TextView status;
  private TextView connection;
  private TextView hidState;
  private LinearLayout deviceList;
  private Button scan;
  private Button grant;
  private Button enable;
  private Button register;
  private Button ctrl;
  private Button alt;
  private Button shift;
  private EditText textInput;
  private boolean pendingScan;
  private boolean ctrlOn;
  private boolean altOn;
  private boolean shiftOn;
  private boolean capsOn;
  private WordPredictor predictor;
  private LinearLayout suggestionRow;
  private HorizontalScrollView suggestionScroll;
  private final StringBuilder typedLine = new StringBuilder();
  private Runnable repeatTask;
  private final Handler keyHandler = new Handler(Looper.getMainLooper());
  private static final String[] SPECIAL_DEFAULTS = {"-", "=", "[", "]", ";", "'", ",", ".", "/"};
  private final String[] specials = SPECIAL_DEFAULTS.clone();
  private final int[] specialUsage = new int[128];
  private int specialTyped;

  @Override
  public String id() {
    return "mod4";
  }

  @Override
  public View create(Activity activity, Host host) {
    this.activity = activity;
    this.host = host;
    predictor = new WordPredictor(host.privateDirectory());
    loadAdaptive();
    activity.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    controller = new BluetoothHidController(activity, controllerListener());

    android.widget.FrameLayout container = new android.widget.FrameLayout(activity);
    container.setBackgroundColor(UiConfig.MODULE_BACKGROUND);
    scanRoot = new LinearLayout(activity);
    scanRoot.setOrientation(LinearLayout.VERTICAL);
    scanRoot.setPadding(dp(10), dp(8), dp(10), dp(10));
    container.addView(scanRoot, new android.widget.FrameLayout.LayoutParams(-1, -1));

    scanRoot.addView(header());
    status = label("Starting Bluetooth remote…", 11, UiConfig.MODULE_MUTED);
    status.setMaxLines(4);
    status.setEllipsize(TextUtils.TruncateAt.END);
    status.setTextIsSelectable(true);
    scanRoot.addView(status);

    scanRoot.addView(accessRow());
    scanRoot.addView(deviceSection());
    scanRoot.addView(remoteSection());
    scanRoot.addView(mediaSection());

    keyboardScreen = new ScrollView(activity);
    keyboardScreen.setFillViewport(true);
    keyboardScreen.setVisibility(View.GONE);
    keyboardScreen.setBackgroundColor(UiConfig.MODULE_BACKGROUND);
    LinearLayout keyboardRoot = new LinearLayout(activity);
    keyboardRoot.setOrientation(LinearLayout.VERTICAL);
    keyboardRoot.setPadding(dp(10), dp(8), dp(10), dp(10));
    keyboardScreen.addView(keyboardRoot, new ScrollView.LayoutParams(-1, -2));
    addCyberKeyboard(keyboardRoot);

    container.addView(keyboardScreen, new android.widget.FrameLayout.LayoutParams(-1, -1));

    if (!permissionsGranted()) {
      container.post(() -> { if (this.activity != null && !permissionsGranted()) requestAccess(); });
    } else {
      controller.start();
    }
    refreshState();
    return container;
  }

  private BluetoothHidController.Listener controllerListener() {
    return new BluetoothHidController.Listener() {
      @Override
      public void onStatus(String message, boolean error) {
        showStatus(message, error);
      }

      @Override
      public void onDevicesChanged() {
        refreshState();
      }

      @Override
      public void onConnectionChanged() {
        refreshState();
      }
    };
  }

  /** Clears objects and typing state left by an earlier screen of this module. */
  private void resetSession() {
    stopRepeat();
    if (controller != null) {
      try { controller.close(); } catch (RuntimeException ignored) {}
    }
    controller = new BluetoothHidController(activity, controllerListener());
    typedLine.setLength(0);
    ctrlOn = false; altOn = false; shiftOn = false; capsOn = false;
    currentLayer = "ABC";
    refreshModifiers();
    if (textInput != null) textInput.setText("");
    if (suggestionRow != null) suggestionRow.removeAllViews();
    if (suggestionScroll != null) suggestionScroll.setVisibility(View.GONE);
    prefs().edit().remove("splitX0").remove("splitX1")
        .remove("splitY0").remove("splitY1").apply();
    showScanScreen();
    if (permissionsGranted()) controller.start();
    refreshState();
    showStatus("Session reset. Pair or connect a device again.", false);
  }

  private View header() {
    LinearLayout row = new LinearLayout(activity);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, 0, 0, dp(4));
    TextView title = label("BLUETOOTH HID REMOTE", 18, UiConfig.MODULE_TEXT);
    title.setTypeface(android.graphics.Typeface.create(UiConfig.STATUS_FONT, android.graphics.Typeface.BOLD));
    row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    hidState = label("HID OFF", 10, UiConfig.MODULE_MUTED);
    hidState.setGravity(Gravity.CENTER);
    row.addView(hidState, new LinearLayout.LayoutParams(dp(82), dp(28)));
    Button reset = chip("RESET", this::resetSession);
    reset.setContentDescription("Reset this Bluetooth keyboard session");
    row.addView(reset, new LinearLayout.LayoutParams(dp(62), dp(28)));
    return row;
  }

  private View accessRow() {
    LinearLayout row = new LinearLayout(activity);
    row.setGravity(Gravity.CENTER_VERTICAL);
    grant = chip("GRANT ACCESS", this::requestAccess);
    enable = chip("ENABLE BT", this::requestEnable);
    register = chip("REGISTER HID", this::registerHid);
    Button openKeyboard = chip("OPEN KEYBOARD", this::showKeyboardScreen);
    row.addView(grant, new LinearLayout.LayoutParams(0, dp(30), 1));
    row.addView(enable, new LinearLayout.LayoutParams(0, dp(30), 1));
    row.addView(register, new LinearLayout.LayoutParams(0, dp(30), 1));
    row.addView(openKeyboard, new LinearLayout.LayoutParams(0, dp(30), 1));
    row.setPadding(0, dp(3), 0, dp(3));
    return row;
  }

  private View deviceSection() {
    LinearLayout panel = new LinearLayout(activity);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(dp(7), dp(6), dp(7), dp(7));
    panel.setBackground(panelBackground(UiConfig.MODULE_ACCENT_ALT));

    LinearLayout bar = new LinearLayout(activity);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    TextView title = label("NEARBY DEVICES", 10, UiConfig.MODULE_ACCENT);
    title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    scan = chip("SCAN", this::scan);
    bar.addView(scan, new LinearLayout.LayoutParams(dp(92), dp(30)));
    panel.addView(bar);

    connection = label("No host connected", 10, UiConfig.MODULE_MUTED);
    connection.setPadding(dp(4), dp(2), dp(4), dp(3));
    panel.addView(connection);

    ScrollView listScroll = new ScrollView(activity);
    listScroll.setFillViewport(false);
    listScroll.setVerticalScrollBarEnabled(true);
    deviceList = new LinearLayout(activity);
    deviceList.setOrientation(LinearLayout.VERTICAL);
    listScroll.addView(deviceList, new ScrollView.LayoutParams(-1, -2));
    panel.addView(listScroll, new LinearLayout.LayoutParams(-1, dp(176)));

    return panel;
  }

  private View remoteSection() {
    LinearLayout panel = new LinearLayout(activity);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(dp(7), dp(6), dp(7), dp(7));
    panel.setBackground(panelBackground(UiConfig.MODULE_ACCENT));
    LinearLayout bar = new LinearLayout(activity);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    TextView title = label("KEYBOARD / TRACKPAD", 10, UiConfig.MODULE_ACCENT);
    title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    panel.addView(bar);

    LinearLayout modifiers = new LinearLayout(activity);
    ctrl = chip("CTRL", () -> toggleModifier(0));
    alt = chip("ALT", () -> toggleModifier(1));
    shift = chip("SHIFT", () -> toggleModifier(2));
    modifiers.addView(ctrl, new LinearLayout.LayoutParams(0, dp(28), 1));
    modifiers.addView(alt, new LinearLayout.LayoutParams(0, dp(28), 1));
    modifiers.addView(shift, new LinearLayout.LayoutParams(0, dp(28), 1));
    panel.addView(modifiers);
    refreshModifiers();

    LinearLayout textRow = new LinearLayout(activity);
    textRow.setGravity(Gravity.CENTER_VERTICAL);
    textInput = new EditText(activity);
    textInput.setHint("Type text for the connected host");
    textInput.setHintTextColor(UiConfig.MODULE_MUTED);
    textInput.setTextColor(UiConfig.MODULE_TEXT);
    textInput.setTextSize(11);
    textInput.setSingleLine(true);
    textInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    textInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
    textRow.addView(textInput, new LinearLayout.LayoutParams(0, dp(30), 1));
    Button send = chip("SEND", this::sendText);
    textRow.addView(send, new LinearLayout.LayoutParams(dp(64), dp(30)));
    panel.addView(textRow, new LinearLayout.LayoutParams(-1, -2));
    textInput.setOnEditorActionListener((view, action, event) -> {
      if (action == EditorInfo.IME_ACTION_SEND) {
        sendText();
        return true;
      }
      return false;
    });

    addKeyRow(panel,
        new String[] {"ESC", "TAB", "BKSP", "ENTER", "SPACE", "DEL"},
        new int[] {41, 43, 42, 40, 44, 76});
    addKeyRow(panel,
        new String[] {"←", "↑", "↓", "→", "HOME", "END"},
        new int[] {80, 82, 81, 79, 74, 77});
    addKeyRow(panel,
        new String[] {"PGUP", "PGDN", "INS", "F1", "F2", "F3"},
        new int[] {75, 78, 73, 58, 59, 60});

    TrackpadView trackpad = new TrackpadView();
    trackpad.setMinimumHeight(dp(145));
    panel.addView(trackpad, new LinearLayout.LayoutParams(-1, dp(145)));

    LinearLayout mouse = new LinearLayout(activity);
    mouse.setGravity(Gravity.CENTER_VERTICAL);
    Button left = chip("LEFT", () -> controller.sendMouse(HidReportDescriptor.MOUSE_LEFT, 0, 0, 0));
    Button release = chip("RELEASE", () -> controller.sendMouse(0, 0, 0, 0));
    Button right = chip("RIGHT", () -> controller.sendMouse(HidReportDescriptor.MOUSE_RIGHT, 0, 0, 0));
    Button up = chip("SCROLL ↑", () -> controller.sendMouse(0, 0, 0, 20));
    Button down = chip("SCROLL ↓", () -> controller.sendMouse(0, 0, 0, -20));
    mouse.addView(left, new LinearLayout.LayoutParams(0, dp(29), 1));
    mouse.addView(release, new LinearLayout.LayoutParams(0, dp(29), 1));
    mouse.addView(right, new LinearLayout.LayoutParams(0, dp(29), 1));
    mouse.addView(up, new LinearLayout.LayoutParams(0, dp(29), 1));
    mouse.addView(down, new LinearLayout.LayoutParams(0, dp(29), 1));
    panel.addView(mouse);
    return panel;
  }

  private String currentLayer="ABC";
  private void bulkText(){
    EditText input=new EditText(activity);
    input.setHint("Type or paste text"); input.setMinLines(2); input.setMaxLines(7);
    android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(activity)
        .setTitle("Send text to connected device").setView(input)
        .setNegativeButton("Cancel",null).setPositiveButton("Send",null).create();
    dialog.setOnShowListener(e->dialog.getButton(-1).setOnClickListener(v->{
      if(controller==null||!controller.isConnected()){input.setError("Connect a device first");return;}
      String value=input.getText().toString();
      if(value.isEmpty()){input.setError("Enter text");return;}
      controller.sendText(value); dialog.dismiss();
    }));
    dialog.show();
  }

  private void addCyberKeyboard(LinearLayout parent) {

    parent.setPadding(dp(6), dp(4), dp(6), dp(4));

    LinearLayout topBar = new LinearLayout(activity);
    topBar.setGravity(Gravity.CENTER_VERTICAL);
    topBar.setPadding(0, 0, 0, dp(6));
    TextView title = label("CYBER COMBO REMOTE", 16, UiConfig.MODULE_TEXT);
    title.setTypeface(android.graphics.Typeface.create(UiConfig.STATUS_FONT, android.graphics.Typeface.BOLD));
    topBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    keyboardConnection = label("", 10, UiConfig.MODULE_TEXT);
    topBar.addView(keyboardConnection, new LinearLayout.LayoutParams(-2, -2));
    Button devices = cyberKey("Devices", 0, false);
    devices.setTextColor(UiConfig.MODULE_ACCENT);
    devices.setOnClickListener(v -> showScanScreen());
    topBar.addView(devices, new LinearLayout.LayoutParams(dp(86), dp(30)));
    parent.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

    LinearLayout trackpadRow = new LinearLayout(activity);
    trackpadRow.setOrientation(LinearLayout.HORIZONTAL);
    trackpadRow.setGravity(Gravity.CENTER_VERTICAL);
    trackpadRow.setPadding(0, dp(4), 0, dp(4));

    TrackpadView trackpad = new TrackpadView();
    trackpad.setBackground(panelBackground(0xff00d4ff));
    trackpadRow.setMinimumHeight(dp(64));

    LinearLayout mouseRow = new LinearLayout(activity);
    mouseRow.setGravity(Gravity.CENTER_HORIZONTAL);
    mouseRow.setPadding(0, 0, dp(4), 0);
    Button left = cyberKey("L", 0, false);
    left.setOnClickListener(v -> controller.sendMouse(HidReportDescriptor.MOUSE_LEFT, 0, 0, 0));
    styleCyberKey(left, false);
    android.graphics.drawable.GradientDrawable leftFrame = (android.graphics.drawable.GradientDrawable) left.getBackground();
    leftFrame.setStroke(dp(1), 0xff9b59ff);
    Button right = cyberKey("R", 0, false);
    right.setOnClickListener(v -> controller.sendMouse(HidReportDescriptor.MOUSE_RIGHT, 0, 0, 0));
    styleCyberKey(right, false);
    android.graphics.drawable.GradientDrawable rightFrame = (android.graphics.drawable.GradientDrawable) right.getBackground();
    rightFrame.setStroke(dp(1), 0xff9b59ff);
    mouseRow.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
    mouseRow.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
    trackpadRow.addView(mouseRow, new LinearLayout.LayoutParams(0, -1, 2));
    trackpadRow.addView(trackpad, new LinearLayout.LayoutParams(0, -1, 3));
    parent.addView(trackpadRow, new LinearLayout.LayoutParams(-1, dp(64), 1));

    suggestionScroll = new HorizontalScrollView(activity);
    suggestionScroll.setHorizontalScrollBarEnabled(false);
    suggestionRow = new LinearLayout(activity);
    suggestionRow.setOrientation(LinearLayout.HORIZONTAL);
    suggestionRow.setPadding(dp(2), 0, dp(2), dp(2));
    suggestionScroll.addView(suggestionRow, new HorizontalScrollView.LayoutParams(-2, -2));
    suggestionScroll.setVisibility(View.GONE);
    parent.addView(suggestionScroll, new LinearLayout.LayoutParams(-1, dp(34)));

    LinearLayout keys = new LinearLayout(activity);
    keys.setOrientation(LinearLayout.VERTICAL);
    parent.addView(keys);
    Button bulk=cyberKey("Text…",0,false);bulk.setOnClickListener(v->bulkText());
    topBar.addView(bulk,new LinearLayout.LayoutParams(dp(52),dp(32)));
    Button files=cyberKey("Files",0,false);
    files.setOnClickListener(v -> {
      Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
          .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
      try { activity.startActivityForResult(pick, 7634); }
      catch (android.content.ActivityNotFoundException e) { showStatus("No document picker installed", true); }
    });
    topBar.addView(files,new LinearLayout.LayoutParams(dp(48),dp(32)));
    Button split=cyberKey("Split",0,false);
    styleCyberKey(split,prefs().getBoolean("split",false));
    split.setOnClickListener(v->{
      boolean next=!prefs().getBoolean("split",false);
      prefs().edit().putBoolean("split",next).apply();
      styleCyberKey(split,next);addKeyboardRows(keys,currentLayer);
    });
    topBar.addView(split,new LinearLayout.LayoutParams(dp(50),dp(32)));
    addKeyboardRows(keys, "ABC");

    keyboardStatus = label("", 10, 0xffffff00);
    parent.addView(keyboardStatus);
    LinearLayout mediaRow = new LinearLayout(activity);
    mediaRow.setGravity(Gravity.CENTER_HORIZONTAL);
    mediaRow.setPadding(0, dp(4), 0, dp(2));
    mediaRow.addView(cyberMedia("⏮", HidReportDescriptor.MEDIA_PREVIOUS), new LinearLayout.LayoutParams(0, dp(30), 1));
    mediaRow.addView(cyberMedia("⏯", HidReportDescriptor.MEDIA_PLAY_PAUSE), new LinearLayout.LayoutParams(0, dp(30), 1));
    mediaRow.addView(cyberMedia("⏭", HidReportDescriptor.MEDIA_NEXT), new LinearLayout.LayoutParams(0, dp(30), 1));
    mediaRow.addView(cyberMedia("🔉", HidReportDescriptor.MEDIA_VOLUME_DOWN), new LinearLayout.LayoutParams(0, dp(30), 1));
    mediaRow.addView(cyberMedia("🔊", HidReportDescriptor.MEDIA_VOLUME_UP), new LinearLayout.LayoutParams(0, dp(30), 1));
    mediaRow.addView(cyberMedia("🔇", HidReportDescriptor.MEDIA_MUTE), new LinearLayout.LayoutParams(0, dp(30), 1));
    parent.addView(mediaRow, new LinearLayout.LayoutParams(-1, -2));
  }

  private void addKeyboardRows(LinearLayout parent, String layer) {
    parent.removeAllViews();
    currentLayer=layer;
    boolean split=prefs().getBoolean("split",false);
    LinearLayout[] halves=new LinearLayout[2];
    if(split){
      LinearLayout across=new LinearLayout(activity);
      parent.addView(across,new LinearLayout.LayoutParams(-1,-2));
      for(int side=0;side<2;side++){
        final int hand=side;
        android.widget.FrameLayout bounds=new android.widget.FrameLayout(activity);
        across.addView(bounds,new LinearLayout.LayoutParams(0,dp(202),1));
        // Each half takes 70% of its column and hugs the outer screen edge.
        LinearLayout holder=new LinearLayout(activity);
        holder.setOrientation(LinearLayout.HORIZONTAL);
        bounds.addView(holder,new android.widget.FrameLayout.LayoutParams(-1,-1));
        LinearLayout half=new LinearLayout(activity);halves[side]=half;
        half.setOrientation(LinearLayout.VERTICAL);
        half.setBackground(panelBackground(UiConfig.MODULE_ACCENT));
        if(side==0){
          holder.addView(half,new LinearLayout.LayoutParams(0,-2,7f));
          holder.addView(new View(activity),new LinearLayout.LayoutParams(0,1,3f));
        }else{
          holder.addView(new View(activity),new LinearLayout.LayoutParams(0,1,3f));
          holder.addView(half,new LinearLayout.LayoutParams(0,-2,7f));
        }
        TextView grip=label("━",10,UiConfig.MODULE_ACCENT);
        grip.setGravity(Gravity.CENTER);grip.setContentDescription(side==0?"Move left keyboard":"Move right keyboard");
        half.addView(grip,new LinearLayout.LayoutParams(-1,dp(18)));
        half.setTranslationX(dp(prefs().getInt("splitX"+side,0)));half.setTranslationY(dp(prefs().getInt("splitY"+side,0)));
        grip.setOnTouchListener(new View.OnTouchListener(){
          float x,y;
          public boolean onTouch(View v,MotionEvent e){
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN){x=e.getRawX()-half.getTranslationX();y=e.getRawY()-half.getTranslationY();return true;}
            if(e.getActionMasked()==MotionEvent.ACTION_MOVE){
              half.setTranslationX(Math.max(-half.getLeft(),Math.min(bounds.getWidth()-half.getRight(),e.getRawX()-x)));
              half.setTranslationY(Math.max(0,Math.min(bounds.getHeight()-half.getHeight(),e.getRawY()-y)));
            }
            if(e.getActionMasked()==MotionEvent.ACTION_UP){
              float density=activity.getResources().getDisplayMetrics().density;
              prefs().edit().putInt("splitX"+hand,Math.round(half.getTranslationX()/density))
                  .putInt("splitY"+hand,Math.round(half.getTranslationY()/density)).apply();
            }
            return true;
          }
        });
      }
    }
    String[][] rows = new String[][] {
        {"Esc", "`", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "⌫"},
        {"Tab", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "[", "]"},
        {"Caps", "A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "'"},
        {"Shift", "Z", "X", "C", "V", "B", "N", "M", ",", ".", "/", "Enter"},
        {"Ctrl", "Win", "Alt", "Space", "←", "↑", "↓", "→", "?123", "Fn"}
    };
    int[][] usages = new int[][] {
        {41,53,30,31,32,33,34,35,36,37,38,39,45,46,42},
        {43,20,26,8,21,23,28,24,12,18,19,47,48},
        {57,4,22,7,9,10,11,13,14,15,51,52},
        {0,29,27,6,25,5,17,16,54,55,56,40},
        {0,0,0,44,80,82,81,79,0,0}
    };
    if ("?123".equals(layer)) {
      rows = new String[][] {
          {"1","2","3","4","5","6","7","8","9","0","⌫"},
          {"!","@","#","$","%","^","&","*","(",")"},
          {"~","`","_","-","+","=","[","]","{","}","|","\\"},
          {"<",">",",",".","/", "?",":",";","'","\"","Enter"},
          {"Ctrl","Alt","Space","←","↑","↓","→","ABC","Fn"}
      };
      usages = new int[][] {new int[11],new int[10],new int[12],new int[11],{0,0,44,80,82,81,79,0,0}};
      usages[0][10] = 42;
      usages[3][10] = 40;
    } else if ("Fn".equals(layer)) {
      rows = new String[][] {
          {"Esc","F1","F2","F3","F4","F5","F6"},
          {"Tab","F7","F8","F9","F10","F11","F12"},
          {"Insert","Home","PgUp","Delete","End","PgDn","⌫"},
          {"PrtSc","Scroll Lock","Pause","Menu","Enter"},
          {"Ctrl","Win","Alt","Shift","←","↑","↓","→","ABC","?123"}
      };
      usages = new int[][] {{41,58,59,60,61,62,63},{43,64,65,66,67,68,69},
          {73,74,75,76,77,78,42},{70,71,72,101,40},{0,0,0,0,80,82,81,79,0,0}};
    }
    for (int row = 0; row < rows.length; row++) {
      LinearLayout line = new LinearLayout(activity);
      line.setGravity(Gravity.CENTER_VERTICAL);
      line.setPadding(0, dp(2), 0, dp(2));
      LinearLayout rightLine = split ? new LinearLayout(activity) : line;
      rightLine.setPadding(0,dp(2),0,dp(2));
      for (int col = 0; col < rows[row].length; col++) {
        String label = rows[row][col];
        int adaptiveSlot = specialSlot(layer, row, col);
        if (adaptiveSlot >= 0) label = specials[adaptiveSlot];
        final String keyLabel = label;
        int usage = usages[row][col];
        float weight = label.equals("Space") ? 3.2f : 1f;
        if (label.equals("Tab") || label.equals("Caps") || label.equals("Shift")
            || label.equals("Enter") || label.equals("Ctrl") || label.equals("Alt")) {
          weight = 1.35f;
        }
        Button key = cyberKey(label, usage, true);
        if (adaptiveSlot >= 0) {
          final String value = label;
          key.setOnClickListener(v -> {
            BluetoothHidController.KeyStroke stroke =
                BluetoothHidController.KeyStroke.forCharacter(value.charAt(0));
            if (stroke == null) return;
            controller.sendKeystroke(
                (modifiers() & ~HidReportDescriptor.MOD_SHIFT) | stroke.modifier, stroke.usage);
            typedLine.append(value.charAt(0));
            updateSuggestions();
          });
        } else if (label.equals("ABC") || label.equals("?123") || label.equals("Fn")) {
          key.setOnClickListener(v -> addKeyboardRows(parent, keyLabel));
        } else if ("?123".equals(layer) && row < 4 && usage == 0) {
          BluetoothHidController.KeyStroke stroke = BluetoothHidController.KeyStroke.forCharacter(label.charAt(0));
          key.setOnClickListener(v -> {
            controller.sendKeystroke((modifiers() & ~HidReportDescriptor.MOD_SHIFT) | stroke.modifier, stroke.usage);
            typedLine.append(keyLabel.charAt(0));
            recordSpecial(keyLabel);
            updateSuggestions();
          });
        } else if (label.equals("Caps")) {
          key.setOnClickListener(v -> {
            capsOn = !capsOn;
            styleCyberKey(key, capsOn);
            controller.sendKeystroke(0, 57);
          });
        } else if (label.equals("Shift")) {
          key.setOnClickListener(v -> {
            shiftOn = !shiftOn;
            refreshModifiers();
            styleCyberKey(key, shiftOn);
          });
        } else if (label.equals("Ctrl")) {
          key.setOnClickListener(v -> {
            ctrlOn = !ctrlOn;
            refreshModifiers();
            styleCyberKey(key, ctrlOn);
          });
        } else if (label.equals("Alt")) {
          key.setOnClickListener(v -> {
            altOn = !altOn;
            refreshModifiers();
            styleCyberKey(key, altOn);
          });
        } else if (label.equals("Win")) {
          key.setContentDescription("Windows Start menu");
          key.setOnClickListener(v -> controller.sendKeystroke(HidReportDescriptor.MOD_GUI, 0));
        } else if (label.equals("⌫") || label.equals("BKSP")) {
          key.setOnClickListener(v -> {
            controller.sendKeystroke(modifiersForUsage(42), 42);
            if (typedLine.length() > 0) typedLine.setLength(typedLine.length() - 1);
            updateSuggestions();
          });
        } else if (label.equals("Space")) {
          key.setOnClickListener(v -> {
            controller.sendKeystroke(modifiersForUsage(usage), 44);
            typedLine.append(' ');
            learnLastWord();
            updateSuggestions();
          });
        } else if (label.equals("Enter")) {
          key.setOnClickListener(v -> {
            controller.sendKeystroke(modifiersForUsage(usage), 40);
            if (predictor != null) predictor.learn(typedLine.toString());
            typedLine.setLength(0);
            updateSuggestions();
          });
        } else if (usage == 0) {
          // Modifier-only key already handled above.
        } else {
          final int finalUsage = usage;
          key.setOnClickListener(v -> {
            int mods = modifiersForUsage(finalUsage);
            controller.sendKeystroke(mods, finalUsage);
            trackKey(keyLabel, finalUsage, mods);
          });
        }
        styleCyberKey(key, (label.equals("Ctrl") && ctrlOn) || (label.equals("Alt") && altOn)
            || (label.equals("Shift") && shiftOn) || (label.equals("Caps") && capsOn));
        LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, dp(30), weight);
        cell.setMargins(dp(1), 0, dp(1), 0);
        (split && col >= (rows[row].length+1)/2 ? rightLine : line).addView(key,cell);
      }
      (split?halves[0]:parent).addView(line,new LinearLayout.LayoutParams(-1,-2));
      if(split)halves[1].addView(rightLine,new LinearLayout.LayoutParams(-1,-2));
    }
  }

  private int modifiersForUsage(int usage) {
    return modifiers();
  }

  // ---------------------------------------------------------------- adaptive specials

  /** Row/column positions of the nine punctuation keys on the primary letter layout. */
  private int specialSlot(String layer, int row, int col) {
    if (!"ABC".equals(layer)) return -1;
    if (row == 0 && col == 12) return 0; // -
    if (row == 0 && col == 13) return 1; // =
    if (row == 1 && col == 11) return 2; // [
    if (row == 1 && col == 12) return 3; // ]
    if (row == 2 && col == 10) return 4; // ;
    if (row == 2 && col == 11) return 5; // '
    if (row == 3 && col == 8) return 6;  // ,
    if (row == 3 && col == 9) return 7;  // .
    if (row == 3 && col == 10) return 8; // /
    return -1;
  }

  /** Remember how often each punctuation key was used on the alternate layout. */
  private void recordSpecial(String value) {
    if (!isSpecial(value)) return;
    char character = value.charAt(0);
    if (specialUsage[character] < 999999) specialUsage[character]++;
    if (++specialTyped >= 5) {
      specialTyped = 0;
      adaptSpecials();
    }
  }

  /**
   * Fill the nine fixed slots with the most-used alternate-layout characters.
   * Existing characters keep their slot; a newcomer only replaces the slot whose
   * current character is used least. Nothing is reordered or shifted sideways.
   */
  private void adaptSpecials() {
    List<Character> ranked = new ArrayList<>();
    for (int code = 33; code < 127; code++) {
      char character = (char) code;
      if (specialUsage[code] < 2 || Character.isLetterOrDigit(character)) continue;
      ranked.add(character);
    }
    Collections.sort(ranked, (left, right) ->
        Integer.compare(specialUsage[right], specialUsage[left]) != 0
            ? Integer.compare(specialUsage[right], specialUsage[left])
            : Character.compare(left, right));
    for (char candidate : ranked) {
      if (containsSpecial(candidate)) continue;
      int slot = leastUsedSlot();
      if (slot < 0 || specialUsage[candidate] <= specialUsage[specials[slot].charAt(0)]) continue;
      specials[slot] = String.valueOf(candidate);
    }
    saveAdaptive();
  }

  private int leastUsedSlot() {
    int best = -1;
    int bestUsage = Integer.MAX_VALUE;
    for (int index = 0; index < specials.length; index++) {
      int usage = specialUsage[specials[index].charAt(0)];
      if (usage < bestUsage) {
        bestUsage = usage;
        best = index;
      }
    }
    return best;
  }

  private boolean containsSpecial(char character) {
    for (String special : specials) {
      if (special.charAt(0) == character) return true;
    }
    return false;
  }

  private static boolean isSpecial(String value) {
    if (value == null || value.length() != 1) return false;
    char character = value.charAt(0);
    return character > 32 && character < 127 && !Character.isLetterOrDigit(character);
  }

  private void loadAdaptive() {
    try {
      SharedPreferences prefs = prefs();
      JSONObject usage = new JSONObject(prefs.getString("specialUsage", "{}"));
      java.util.Iterator<String> keys = usage.keys();
      while (keys.hasNext()) {
        String key = keys.next();
        if (key.length() != 1) continue;
        char character = key.charAt(0);
        if (character < specialUsage.length) specialUsage[character] = usage.optInt(key);
      }
      JSONArray slots = new JSONArray(prefs.getString("specialSlots", "[]"));
      for (int index = 0; index < specials.length && index < slots.length(); index++) {
        String value = slots.optString(index, "");
        if (isSpecial(value)) specials[index] = value;
      }
    } catch (Exception ignored) {
      // A fresh install keeps the nine familiar defaults.
    }
  }

  private void saveAdaptive() {
    try {
      JSONObject usage = new JSONObject();
      for (int code = 33; code < specialUsage.length; code++) {
        if (specialUsage[code] > 0) usage.put(String.valueOf((char) code), specialUsage[code]);
      }
      JSONArray slots = new JSONArray();
      for (String special : specials) slots.put(special);
      prefs().edit().putString("specialUsage", usage.toString())
          .putString("specialSlots", slots.toString()).apply();
    } catch (Exception ignored) {
      // Losing adaptive statistics must never block typing.
    }
  }

  private SharedPreferences prefs() {
    return activity.getSharedPreferences("btkeyboard", Context.MODE_PRIVATE);
  }

  private Button cyberKey(String text, int usage, boolean keyboard) {
    Button button = new NormalizedButton(activity);
    // The host button style supplies a tint that otherwise recolors our keycap drawable.
    button.setBackgroundTintList(null);
    button.setStateListAnimator(null);
    button.setText(text);
    button.setTextSize(9);
    button.setTextColor(UiConfig.MODULE_TEXT);
    button.setAllCaps(false);
    button.setSingleLine(true);
    button.setMinHeight(0);
    button.setMinimumHeight(0);
    button.setMinWidth(0);
    button.setMinimumWidth(0);
    button.setPadding(dp(2), 0, dp(2), 0);
    android.graphics.drawable.GradientDrawable frame = new android.graphics.drawable.GradientDrawable();
    frame.setColor(0xff000000);
    frame.setCornerRadius(dp(6));
    frame.setStroke(dp(1), 0xff2a3555);
    button.setBackground(frame);
    button.setTextColor(0xfff8fafc);
    button.setOnClickListener(v -> {});
    android.graphics.drawable.StateListDrawable highlight=new android.graphics.drawable.StateListDrawable();
    android.graphics.drawable.GradientDrawable pressed=new android.graphics.drawable.GradientDrawable();
    pressed.setColor(0x8844dbd3);pressed.setCornerRadius(dp(6));pressed.setStroke(dp(2),0xff90ffed);
    highlight.addState(new int[]{android.R.attr.state_pressed},pressed);button.setForeground(highlight);
    button.setOnTouchListener((view,event)->{
      boolean delete="⌫".equals(text)||"BKSP".equals(text);
      switch(event.getActionMasked()){
        case MotionEvent.ACTION_DOWN:
          view.setPressed(true);
          view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
          if(delete){view.performClick();startRepeat(view::performClick);}
          return true;
        case MotionEvent.ACTION_MOVE:
          boolean inside=event.getX()>=0&&event.getX()<view.getWidth()&&event.getY()>=0&&event.getY()<view.getHeight();
          view.setPressed(inside);if(delete&&!inside)stopRepeat();return true;
        case MotionEvent.ACTION_UP:
          boolean commit=view.isPressed() && event.getX()>=0 && event.getX()<view.getWidth()
              && event.getY()>=0 && event.getY()<view.getHeight();
          view.setPressed(false);if(delete)stopRepeat();else if(commit)view.performClick();return true;
        case MotionEvent.ACTION_CANCEL:
          view.setPressed(false);if(delete)stopRepeat();return true;
        default:return true;
      }
    });
    return button;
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

  private void trackKey(String label, int usage, int mods) {
    if (usage == 42) {
      if (typedLine.length() > 0) typedLine.setLength(typedLine.length() - 1);
    } else if (usage == 43) {
      typedLine.append(' ');
    } else if (usage == 41) {
      // ESC does not add text.
    } else if ((mods & (HidReportDescriptor.MOD_CTRL | HidReportDescriptor.MOD_ALT)) != 0) {
      return;
    } else if (label.length() == 1) {
      typedLine.append(Character.toLowerCase(label.charAt(0)));
    }
    updateSuggestions();
  }

  private void learnLastWord() {
    if (predictor == null) return;
    String line = typedLine.toString();
    int end = line.length();
    while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) end--;
    int start = end;
    while (start > 0 && !Character.isWhitespace(line.charAt(start - 1))) start--;
    String word = line.substring(start, end).trim();
    if (!word.isEmpty()) predictor.learnWord(word);
  }

  private void updateSuggestions() {
    if (suggestionRow == null || suggestionScroll == null || predictor == null) return;
    List<String> suggestions = predictor.suggest(typedLine.toString(), 8);
    suggestionRow.removeAllViews();
    if (suggestions.isEmpty()) {
      suggestionScroll.setVisibility(View.GONE);
      return;
    }
    suggestionScroll.setVisibility(View.VISIBLE);
    for (final String word : suggestions) {
      Button item = chip(word, () -> applySuggestion(word));
      item.setTextSize(10);
      item.setTextColor(UiConfig.MODULE_TEXT);
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(28));
      params.setMargins(dp(1), 0, dp(1), 0);
      suggestionRow.addView(item, params);
    }
  }

  private void applySuggestion(String word) {
    if (controller == null || word == null || word.isEmpty()) return;
    String prefix = WordPredictor.prefix(typedLine.toString());
    if (prefix.isEmpty()) {
      controller.sendText(word + " ");
      typedLine.append(word).append(' ');
      if (predictor != null) predictor.learnWord(word);
    } else {
      for (int index = 0; index < prefix.length(); index++) {
        controller.sendKeystroke(0, 42);
      }
      typedLine.setLength(typedLine.length() - prefix.length());
      controller.sendText(word);
      typedLine.append(word);
      if (predictor != null) predictor.learnWord(word);
    }
    updateSuggestions();
  }

  private Button cyberMedia(String text, int usage) {
    Button button = cyberKey(text, usage, false);
    button.setOnClickListener(v -> controller.sendConsumer(usage));
    android.graphics.drawable.GradientDrawable frame =
        (android.graphics.drawable.GradientDrawable) button.getBackground();
    frame.setStroke(dp(1), 0xff00d4ff);
    return button;
  }

  private Button cyberSideButton(String text, Runnable action) {
    Button button = new NormalizedButton(activity);
    button.setText(text);
    button.setTextSize(12);
    button.setTextColor(0xff333333);
    button.setAllCaps(false);
    button.setMinHeight(0);
    button.setMinimumHeight(0);
    button.setMinWidth(0);
    button.setMinimumWidth(0);
    button.setPadding(0, 0, 0, 0);
    android.graphics.drawable.GradientDrawable frame = new android.graphics.drawable.GradientDrawable();
    frame.setColor(0xfff2e8cf);
    frame.setCornerRadius(dp(21));
    button.setBackground(frame);
    button.setOnClickListener(v -> {
      try { action.run(); } catch (Throwable error) { showStatus("Action failed: " + error.getMessage(), true); }
    });
    return button;
  }

  private void styleCyberKey(Button button, boolean active) {
    if (button == null) return;
    android.graphics.drawable.GradientDrawable frame = new android.graphics.drawable.GradientDrawable();
    frame.setColor(0xff000000);
    frame.setCornerRadius(dp(6));
    frame.setStroke(dp(1), active ? 0xff00d4ff : 0xff2a3555);
    button.setTextColor(active ? 0xff00d4ff : 0xfff8fafc);
    button.setBackground(frame);
  }

  private View mediaSection() {
    LinearLayout row = new LinearLayout(activity);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, dp(5), 0, 0);
    row.setMinimumHeight(dp(32));
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(30), 1);
    row.addView(mediaButton("PREV", HidReportDescriptor.MEDIA_PREVIOUS), params);
    row.addView(mediaButton("PLAY", HidReportDescriptor.MEDIA_PLAY_PAUSE),
        new LinearLayout.LayoutParams(0, dp(30), 1));
    row.addView(mediaButton("NEXT", HidReportDescriptor.MEDIA_NEXT),
        new LinearLayout.LayoutParams(0, dp(30), 1));
    row.addView(mediaButton("VOL-", HidReportDescriptor.MEDIA_VOLUME_DOWN),
        new LinearLayout.LayoutParams(0, dp(30), 1));
    row.addView(mediaButton("MUTE", HidReportDescriptor.MEDIA_MUTE),
        new LinearLayout.LayoutParams(0, dp(30), 1));
    row.addView(mediaButton("VOL+", HidReportDescriptor.MEDIA_VOLUME_UP),
        new LinearLayout.LayoutParams(0, dp(30), 1));
    return row;
  }

  private Button mediaButton(String text, int usage) {
    return chip(text, () -> controller.sendConsumer(usage));
  }

  private void addKeyRow(LinearLayout parent, String[] labels, int[] usages) {
    LinearLayout row = new LinearLayout(activity);
    row.setGravity(Gravity.CENTER_VERTICAL);
    for (int index = 0; index < labels.length; index++) {
      final int usage = usages[index];
      row.addView(chip(labels[index], () -> sendKey(usage)), weight());
    }
    parent.addView(row, new LinearLayout.LayoutParams(-1, dp(29)));
  }

  private void sendKey(int usage) {
    controller.sendKeystroke(modifiers(), usage);
  }

  private int modifiers() {
    return (ctrlOn ? HidReportDescriptor.MOD_CTRL : 0)
        | (altOn ? HidReportDescriptor.MOD_ALT : 0)
        | (shiftOn ? HidReportDescriptor.MOD_SHIFT : 0);
  }

  private void sendText() {
    String value = textInput.getText().toString();
    if (value.isEmpty()) {
      showStatus("Type some text first.", true);
      return;
    }
    controller.sendText(value);
    typedLine.append(value);
    if (predictor != null) predictor.learn(value);
    textInput.setText("");
    updateSuggestions();
    showStatus("Sending " + value.length() + " character(s)…", false);
  }

  private void toggleModifier(int which) {
    if (which == 0) ctrlOn = !ctrlOn;
    if (which == 1) altOn = !altOn;
    if (which == 2) shiftOn = !shiftOn;
    refreshModifiers();
  }

  private void refreshModifiers() {
    styleModifier(ctrl, ctrlOn);
    styleModifier(alt, altOn);
    styleModifier(shift, shiftOn);
  }

  private void styleModifier(Button button, boolean active) {
    if (button == null) return;
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(active ? 0xff00d4ff : 0xff1a2238);
    frame.setCornerRadius(dp(6));
    frame.setStroke(dp(1), active ? 0xff00d4ff : 0xff2a3555);
    button.setTextColor(active ? 0xff000000 : 0xfff8fafc);
    button.setBackground(frame);
  }

  private void scan() {
    if (Build.VERSION.SDK_INT <= 30 && activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        != PackageManager.PERMISSION_GRANTED) {
      activity.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 7635);
      return;
    }
    if (controller.isScanning()) {
      controller.stopDiscovery("Scan stopped.");
      refreshState();
      return;
    }
    if (!ensureAccess()) {
      pendingScan = true;
      return;
    }
    controller.startDiscovery();
    refreshState();
  }

  private void requestAccess() {
    if (permissionsGranted()) {
      controller.start();
      refreshState();
      return;
    }
    if (Build.VERSION.SDK_INT >= 31) {
      activity.requestPermissions(new String[] {
          Manifest.permission.BLUETOOTH_CONNECT,
          Manifest.permission.BLUETOOTH_SCAN,
          Manifest.permission.BLUETOOTH_ADVERTISE
      }, REQUEST_ACCESS);
    }
    showStatus("Allow Nearby devices access for oTraiL.", false);
  }

  private boolean ensureAccess() {
    if (!permissionsGranted()) {
      requestAccess();
      return false;
    }
    BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
    if (adapter == null) {
      showStatus("This phone has no Bluetooth adapter.", true);
      return false;
    }
    if (!adapter.isEnabled()) {
      requestEnable();
      return false;
    }
    return true;
  }

  private void requestEnable() {
    try {
      activity.startActivityForResult(
          new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE);
      showStatus("Confirm turning on Bluetooth, then return to scan.", false);
    } catch (Exception error) {
      showStatus("Could not open Bluetooth settings: " + error.getMessage(), true);
    }
  }

  private void registerHid() {
    if (!ensureAccess()) return;
    controller.init();
    controller.registerHid();
  }

  private boolean permissionsGranted() {
    if (Build.VERSION.SDK_INT < 31) return true;
    return activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
            == PackageManager.PERMISSION_GRANTED
        && activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
            == PackageManager.PERMISSION_GRANTED
        && activity.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
  }

  @Override
  public void permissionResult(int request, String[] permissions, int[] grants) {
    if (request == 7635) {
      if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) scan();
      else showStatus("Location permission is required for Bluetooth discovery on Android 11.", true);
      return;
    }
    if (request != REQUEST_ACCESS) return;
    if (permissionsGranted()) {
      showStatus("Bluetooth access granted. Starting HID remote…", false);
      controller.start();
      refreshState();
      if (pendingScan) {
        pendingScan = false;
        controller.startDiscovery();
      }
    } else {
      pendingScan = false;
      showStatus("Bluetooth access denied. Tap GRANT ACCESS or open app settings.", true);
      if (!activity.shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
        new android.app.AlertDialog.Builder(activity).setMessage("Allow Nearby devices in Android app settings?")
            .setNegativeButton("Cancel", null).setPositiveButton("Settings", (d,w) -> offerSettings()).show();
    }
  }

  private void offerSettings() {
    try {
      activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
          android.net.Uri.parse("package:" + activity.getPackageName())));
    } catch (Exception ignored) {
      // The device may not expose the app-details page.
    }
  }

  @Override
  public void activityResult(int request, int result, Intent data) {
    if (request == 7634) {
      if (result != Activity.RESULT_OK || data == null) return;
      java.util.ArrayList<android.net.Uri> files = new java.util.ArrayList<>();
      if (data.getClipData() != null) {
        for (int i = 0; i < data.getClipData().getItemCount(); i++) {
          android.net.Uri uri = data.getClipData().getItemAt(i).getUri();
          if (uri != null && "content".equals(uri.getScheme())) files.add(uri);
        }
      } else if (data.getData() != null && "content".equals(data.getData().getScheme())) files.add(data.getData());
      if (files.isEmpty()) return;
      boolean multiple = files.size() > 1;
      Intent share = new Intent(multiple ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
      String mime = multiple ? null : activity.getContentResolver().getType(files.get(0));
      share.setType(mime == null ? "*/*" : mime);
      if (multiple) share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, files);
      else share.putExtra(Intent.EXTRA_STREAM, files.get(0));
      android.content.ClipData clip = android.content.ClipData.newRawUri("File", files.get(0));
      for (int i = 1; i < files.size(); i++) clip.addItem(new android.content.ClipData.Item(files.get(i)));
      share.setClipData(clip);
      share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      try { activity.startActivity(Intent.createChooser(share, "Send files via Bluetooth or another app")); }
      catch (android.content.ActivityNotFoundException e) { showStatus("No file sharing app installed", true); }
      return;
    }
    if (request != REQUEST_ENABLE) return;
    if (result == Activity.RESULT_OK) {
      showStatus("Bluetooth enabled. Refreshing devices…", false);
      controller.refresh();
      controller.init();
      if (pendingScan) {
        pendingScan = false;
        controller.startDiscovery();
      }
    } else if (pendingScan) {
      pendingScan = false;
      showStatus("Bluetooth is still off; scanning needs Bluetooth enabled.", true);
    }
  }

  @Override
  public void resume() {
    if (activity == null || controller == null) return;
    if (permissionsGranted()) {
      controller.start();
      controller.refresh();
    }
    refreshState();
  }

  @Override
  public void pause() {
    if (controller != null) controller.stopDiscovery(null);
  }

  @Override
  public boolean backPressed() {
    if (keyboardVisible) {
      showScanScreen();
      return true;
    }
    return false;
  }

  @Override
  public void close() {
    stopRepeat();
    saveAdaptive();
    if (predictor != null) predictor.save();
    predictor = null;
    suggestionRow = null;
    suggestionScroll = null;
    typedLine.setLength(0);
    if (controller != null) controller.close();
    controller = null;
    keyboardScreen = null;
    scanRoot = null;
    activity = null;
    host = null;
  }

  private void refreshDevices() {
    if (deviceList == null || activity == null) return;
    withActivity(() -> {
      if (deviceList == null || controller == null) return;
      deviceList.removeAllViews();
      List<BluetoothHidController.DeviceEntry> devices = controller.devices();
      if (devices.isEmpty()) {
        TextView empty = label(controller.isScanning()
            ? "Scanning… no devices found yet."
            : "No nearby devices yet. Tap SCAN; make the host discoverable first.", 10,
            UiConfig.MODULE_MUTED);
        empty.setPadding(dp(5), dp(8), dp(5), dp(8));
        deviceList.addView(empty);
        return;
      }
      for (BluetoothHidController.DeviceEntry entry : devices) {
        deviceList.addView(deviceRow(entry), new LinearLayout.LayoutParams(-1, dp(48)));
      }
    });
  }

  private View deviceRow(BluetoothHidController.DeviceEntry entry) {
    LinearLayout row = new LinearLayout(activity);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(dp(5), dp(3), dp(4), dp(3));
    row.setBackground(panelBackground(
        entry.isConnected() ? UiConfig.MODULE_ACCENT : UiConfig.MODULE_DIVIDER));

    LinearLayout text = new LinearLayout(activity);
    text.setOrientation(LinearLayout.VERTICAL);
    TextView name = label(entry.label(), 11, UiConfig.MODULE_TEXT);
    name.setSingleLine(true);
    name.setEllipsize(TextUtils.TruncateAt.END);
    String signal = entry.rssi > -127 ? " · " + entry.rssi + " dBm" : "";
    TextView meta = label(entry.address() + " · " + entry.stateLabel() + signal, 9,
        entry.bonded ? UiConfig.MODULE_ACCENT_ALT : UiConfig.MODULE_MUTED);
    meta.setSingleLine(true);
    text.addView(name);
    text.addView(meta);
    row.addView(text, new LinearLayout.LayoutParams(0, -1, 1));

    boolean connected = entry.isConnected();
    String action = connected ? "CONNECTED" : entry.bonded ? "CONNECT" : "PAIR";
    Button button = chip(action, () -> chooseDevice(entry));
    button.setTextSize(9);
    button.setEnabled(!connected);
    row.addView(button, new LinearLayout.LayoutParams(dp(86), dp(30)));
    row.setOnClickListener(view -> chooseDevice(entry));
    return row;
  }

  private void chooseDevice(BluetoothHidController.DeviceEntry entry) {
    if (!ensureAccess()) return;
    try {
      if (entry.device.getBondState() == BluetoothDevice.BOND_BONDED) {
        controller.connect(entry.device);
      } else {
        controller.pair(entry.device);
      }
    } catch (SecurityException error) {
      showStatus("Bluetooth permission denied: " + error.getMessage(), true);
    }
    refreshDevices();
  }

  private void showKeyboardScreen() {
    if (keyboardScreen == null || scanRoot == null) return;
    withActivity(() -> {
      keyboardDismissed = false;
      scanRoot.setVisibility(View.GONE);
      keyboardScreen.setVisibility(View.VISIBLE);
      keyboardVisible = true;
    });
  }

  private void showScanScreen() {
    if (keyboardScreen == null || scanRoot == null) return;
    withActivity(() -> {
      keyboardDismissed = true;
      keyboardScreen.setVisibility(View.GONE);
      scanRoot.setVisibility(View.VISIBLE);
      keyboardVisible = false;
    });
  }

  private void withActivity(Runnable action) {
    Activity owner = activity;
    if (owner != null) owner.runOnUiThread(() -> {
      if (activity == owner && !owner.isDestroyed() && !owner.isFinishing()) action.run();
    });
  }

  private void refreshState() {
    withActivity(() -> {
      if (controller == null) return;
      boolean connected = controller.isConnected();
      keyboardConnection.setText(connected ? "● CONNECTED" : "○ DISCONNECTED");
      keyboardConnection.setTextColor(connected ? 0xff55ff55 : 0xffff3838);
      if (connection != null) {
        connection.setText(connected
            ? "Live host · " + controller.connectedName()
            : "No host connected · pair a device, then connect");
        connection.setTextColor(connected ? UiConfig.MODULE_ACCENT : UiConfig.MODULE_MUTED);
      }
      if (hidState != null) {
        hidState.setText(controller.isRegistered() ? "HID READY" : "HID OFF");
        hidState.setTextColor(controller.isRegistered()
            ? UiConfig.MODULE_DOT_ONLINE : UiConfig.MODULE_MUTED);
      }
      if (scan != null) scan.setText(controller.isScanning() ? "STOP SCAN" : "SCAN");
      if (grant != null) grant.setVisibility(permissionsGranted() ? View.GONE : View.VISIBLE);
      if (connected && !wasConnected && !keyboardDismissed) showKeyboardScreen();
      if (!connected) {
        keyboardDismissed = false;
        showScanScreen();
      }
      wasConnected = connected;
      refreshDevices();
    });
  }

  private void showStatus(String message, boolean error) {
    withActivity(() -> {
      if (keyboardStatus != null) keyboardStatus.setText(message);
      if (status == null) return;
      status.setText(message);
      status.setTextColor(error ? UiConfig.TERMINAL_ERROR : UiConfig.MODULE_MUTED);
    });
  }

  private TextView label(String text, int size, int color) {
    TextView view = new TextView(activity);
    view.setText(text);
    view.setTextSize(size);
    view.setTextColor(color);
    view.setIncludeFontPadding(false);
    view.setPadding(dp(3), dp(2), dp(3), dp(2));
    return view;
  }

  private Button chip(String text, Runnable action) {
    Button button = new NormalizedButton(activity);
    button.setText(text);
    button.setTextSize(9);
    button.setTextColor(UiConfig.MODULE_TEXT);
    button.setAllCaps(false);
    button.setSingleLine(true);
    button.setEllipsize(TextUtils.TruncateAt.END);
    button.setMinHeight(0);
    button.setMinimumHeight(0);
    button.setMinWidth(0);
    button.setMinimumWidth(0);
    button.setPadding(dp(2), 0, dp(2), 0);
    button.setBackgroundTintList(null);
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(UiConfig.MODULE_SURFACE_ALT);
    frame.setCornerRadius(dp(6));
    frame.setStroke(dp(1), UiConfig.MODULE_DIVIDER);
    button.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x44ffffff), frame, null));
    button.setOnClickListener(view -> {
      try {
        action.run();
      } catch (Throwable error) {
        showStatus("Action failed: " + error.getClass().getSimpleName()
            + ": " + error.getMessage(), true);
      }
    });
    return button;
  }

  private GradientDrawable panelBackground(int accent) {
    GradientDrawable background = new GradientDrawable();
    background.setColor(UiConfig.MODULE_SURFACE);
    background.setCornerRadius(dp(10));
    background.setStroke(dp(1), accent);
    return background;
  }

  private LinearLayout.LayoutParams weight() {
    return new LinearLayout.LayoutParams(0, -1, 1);
  }

  private int dp(int value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }

  private final class TrackpadView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float lastX;
    private float lastY;
    private float remainderX;
    private float remainderY;
    private long downAt;
    private boolean moved;
    private boolean twoFingers;
    private boolean held;
    private float wheelRemainder;
    private final Runnable hold = () -> {
      held = true;
      controller.sendMouse(HidReportDescriptor.MOUSE_LEFT, 0, 0, 0);
    };

    private void releaseHold() {
      removeCallbacks(hold);
      if (held) controller.sendMouse(0, 0, 0, 0);
      held = false;
    }

    @Override protected void onDetachedFromWindow() {
      releaseHold();
      super.onDetachedFromWindow();
    }

    TrackpadView() {
      super(activity);
      setBackground(panelBackground(UiConfig.MODULE_DIVIDER));
      setContentDescription("Trackpad. Drag to move the pointer, tap for left click.");
    }

    @Override
    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      paint.setColor(UiConfig.MODULE_MUTED);
      paint.setTextSize(dp(10));
      paint.setTextAlign(Paint.Align.CENTER);
      canvas.drawText("TRACKPAD · drag to move · tap to click", getWidth() / 2f,
          getHeight() / 2f, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          getParent().requestDisallowInterceptTouchEvent(true);
          lastX = event.getX();
          lastY = event.getY();
          remainderX = 0;
          remainderY = 0;
          downAt = System.currentTimeMillis();
          moved = false;
          twoFingers = false;
          wheelRemainder = 0;
          postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout());
          return true;
        case MotionEvent.ACTION_POINTER_DOWN:
          releaseHold();
          twoFingers = true;
          lastY = averageY(event);
          return true;
        case MotionEvent.ACTION_MOVE:
          if (event.getPointerCount() >= 2) {
            float y = averageY(event);
            wheelRemainder += (lastY - y) / 7f;
            int wheel = (int) wheelRemainder;
            wheelRemainder -= wheel;
            lastY = y;
            if (wheel != 0) {
              moved = true;
              controller.sendMouse(0, 0, 0, wheel);
            }
            return true;
          }
          if (twoFingers) return true;
          float dx = event.getX() - lastX;
          float dy = event.getY() - lastY;
          lastX = event.getX();
          lastY = event.getY();
          remainderX += dx * 1.2f;
          remainderY += dy * 1.2f;
          int moveX = (int) remainderX;
          int moveY = (int) remainderY;
          remainderX -= moveX;
          remainderY -= moveY;
          if (moveX != 0 || moveY != 0) {
            removeCallbacks(hold);
            moved = true;
            controller.sendMouse(held ? HidReportDescriptor.MOUSE_LEFT : 0, moveX, moveY, 0);
          }
          return true;
        case MotionEvent.ACTION_UP:
          getParent().requestDisallowInterceptTouchEvent(false);
          if (!twoFingers && !held && !moved) {
            controller.sendMouse(HidReportDescriptor.MOUSE_LEFT, 0, 0, 0);
            controller.sendMouse(0, 0, 0, 0);
            performClick();
          }
          releaseHold();
          return true;
        case MotionEvent.ACTION_CANCEL:
          releaseHold();
          getParent().requestDisallowInterceptTouchEvent(false);
          return true;
        default:
          return super.onTouchEvent(event);
      }
    }

    @Override
    public boolean performClick() {
      super.performClick();
      return true;
    }

    private float averageY(MotionEvent event) {
      float total = 0;
      for (int index = 0; index < event.getPointerCount(); index++) {
        total += event.getY(index);
      }
      return total / event.getPointerCount();
    }
  }
}
