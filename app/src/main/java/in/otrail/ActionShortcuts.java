package in.otrail;

import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.regex.*;

/** Window-local shortcuts. Existing editor bindings are reserved before assigning other keys. */
final class ActionShortcuts {
  private static final Pattern PREFIX = Pattern.compile("^Ctrl\\+([A-Za-z]) : (.+)$");
  private static final String KEYS = "abcdefghijklmnopqrstuvwxyz0123456789";
  // Preserve getText() for modules which use it as a filename, tab title or command.
  private static final class Caption implements android.text.method.TransformationMethod {
    final String raw,shown;
    final android.text.method.TransformationMethod original;
    Caption(String raw,String shown,android.text.method.TransformationMethod original){
      this.raw=raw; this.shown=shown; this.original=original;
    }
    public CharSequence getTransformation(CharSequence text,View view){
      return raw.contentEquals(text) ? shown : text;
    }
    public void onFocusChanged(View v,CharSequence source,boolean focused,int direction,android.graphics.Rect rect){
      if(original!=null)original.onFocusChanged(v,source,focused,direction,rect);
    }
  }
  private static final Pattern SUFFIX = Pattern.compile("^(.+)\\(([a-z])\\)$");
  private static String explicitKey(String text) {
    Matcher old=PREFIX.matcher(text),suffix=SUFFIX.matcher(text);
    return old.matches()?old.group(1).toLowerCase(Locale.ROOT):suffix.matches()?suffix.group(2):"";
  }
  private String sequence="";
  private long sequenceAt;
  private final Map<String,View> actions = new HashMap<>();

  static void markModule(View root,String id) {
    if ("mod4".equals(id) || "mod14".equals(id)) root.setTag(R.id.shortcut_exempt,true);
  }

  static void attach(View root) {
    ActionShortcuts shortcuts = new ActionShortcuts();
    root.setTag(R.id.action_shortcuts,shortcuts);
    root.getViewTreeObserver().addOnGlobalLayoutListener(() -> shortcuts.refresh(root));
    root.addOnUnhandledKeyEventListener((v,e) -> !shellWindow(root) && shortcuts.handle(e,false));
    shortcuts.refresh(root);
  }

  static boolean shellWindow(View root){
    if(root.getTag(R.id.shortcut_owner) instanceof android.app.Activity owner)return shellActive(owner);
    android.content.Context context=root.getContext();
    while(context instanceof android.content.ContextWrapper wrapper){
      if(context instanceof android.app.Activity a)return shellActive(a);
      context=wrapper.getBaseContext();
    }
    return false;
  }
  static boolean shellActive(android.app.Activity a){
    if(a instanceof MainActivity main)return main.shellFocused();
    if(a instanceof ModuleWorkspaceActivity workspace)return "mod3".equals(workspace.notesScope());
    return a instanceof ModuleActivity && "mod3".equals(a.getIntent().getStringExtra("id"));
  }
  static boolean shellAction(android.app.Activity a,KeyEvent e){
    Object value=a.getWindow().getDecorView().getTag(R.id.action_shortcuts);
    return value instanceof ActionShortcuts shortcuts && shortcuts.handle(e,true);
  }
  private record Control(TextView label,View target) {}
  private void collect(View view,List<Control> buttons) {
    if(view.getVisibility()!=View.VISIBLE || Boolean.TRUE.equals(view.getTag(R.id.shortcut_exempt))) return;
    if(view.isClickable() && view instanceof TextView label && !(view instanceof EditText)
        && label.getText().length()>0) buttons.add(new Control(label,view));
    if(view instanceof ViewGroup group){
      // TP home actions are clickable cards containing a title and subtitle.
      if(group.isClickable() && group.getChildCount()==1 && group.getChildAt(0) instanceof LinearLayout labels
          && labels.getChildCount()>0 && labels.getChildAt(0) instanceof TextView title
          && !title.isClickable() && !(title instanceof EditText) && title.getText().length()>0)
        buttons.add(new Control(title,group));
      for(int i=0;i<group.getChildCount();i++) collect(group.getChildAt(i),buttons);
    }
  }

  private void refresh(View root) {
    List<Control> buttons = new ArrayList<>();
    View drawer=root.findViewById(R.id.extensions_drawer), menu=root.findViewById(R.id.map_menu_panel);
    if(drawer!=null && drawer.isShown())collect(drawer,buttons);
    else if(menu==null || !menu.isShown()) collect(root,buttons);
    actions.clear();
    // Multiple controls for the same explicit editor command share its binding.
    for (Control control : buttons) {
      TextView button=control.label;
      String raw = button.getText().toString();
      Matcher explicit = PREFIX.matcher(raw);
      String key=explicitKey(raw);
      if(!key.isEmpty()) bind(control,raw,explicit.matches()?explicit.group(2):raw.substring(0,raw.length()-3),key);
    }
    int overflow=0;
    Set<Control> assigned=new HashSet<>();
    for(Control control:buttons){
      String raw=control.label.getText().toString();
      String key=switch(raw.toLowerCase(Locale.ROOT)){
        case "save" -> "s"; case "undo" -> "z"; case "redo" -> "y";
        case "find" -> "f"; case "open" -> "o"; default -> "";
      };
      if(!key.isEmpty() && !actions.containsKey(key)){
        bind(control,raw,raw,key);
        assigned.add(control);
      }
    }
    for (Control control : buttons) {
      TextView button=control.label;
      String raw = button.getText().toString();
      if(assigned.contains(control) || !explicitKey(raw).isEmpty()) continue;
      String key=available(raw.toLowerCase(Locale.ROOT)+KEYS);
      if(key.isEmpty()){
        for(int i=1;i<=11;i++) if(!actions.containsKey("f"+i)){key="f"+i;break;}
      }
      if(key.isEmpty()) key="f12 "+(++overflow)+" enter";
      bind(control,raw,raw,key);
    }
  }

  private String available(String candidates) {
    for(int i=0;i<candidates.length();i++){
      char c=candidates.charAt(i);
      if(KEYS.indexOf(c)>=0 && !actions.containsKey(String.valueOf(c)))return String.valueOf(c);
    }
    return "";
  }

  private void bind(Control control,String raw,String title,String key) {
    TextView button=control.label;
    if(title.equals(title.toUpperCase(Locale.ROOT)) && title.length()>1)
      title=title.substring(0,1)+title.substring(1).toLowerCase(Locale.ROOT);
    String shown=title+"("+key+")";
    android.text.method.TransformationMethod method=button.getTransformationMethod();
    if(!(method instanceof Caption previous && previous.raw.equals(raw) && previous.shown.equals(shown))){
      button.setTransformationMethod(new Caption(raw,shown,method instanceof Caption old ? old.original : method));
    }
    if(control.target.isEnabled() || !actions.containsKey(key)) actions.put(key,control.target);
  }

  private boolean handle(KeyEvent event,boolean shell) {
    if (!event.hasModifiers(KeyEvent.META_CTRL_ON|(shell?KeyEvent.META_ALT_ON:0))) return false;
    int code=event.getKeyCode();
    String key;
    if(code>=KeyEvent.KEYCODE_A && code<=KeyEvent.KEYCODE_Z)
      key=String.valueOf((char)('a'+code-KeyEvent.KEYCODE_A));
    else if(code>=KeyEvent.KEYCODE_0 && code<=KeyEvent.KEYCODE_9)
      key=String.valueOf((char)('0'+code-KeyEvent.KEYCODE_0));
    else if(code>=KeyEvent.KEYCODE_F1 && code<=KeyEvent.KEYCODE_F12)
      key="f"+(code-KeyEvent.KEYCODE_F1+1);
    else if(code==KeyEvent.KEYCODE_ENTER)key="enter";
    else return false;
    long now=event.getEventTime();
    if(now-sequenceAt>4000)sequence="";
    if(key.equals("f12") && actions.containsKey("f12 1 enter")){
      if(event.getAction()==KeyEvent.ACTION_DOWN){sequence="f12 ";sequenceAt=now;}
      return true;
    }
    if(!sequence.isEmpty()){
      if(key.length()==1 && Character.isDigit(key.charAt(0))){
        if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0){sequence+=key;sequenceAt=now;}
        return true;
      }
      if(key.equals("enter"))key=sequence+" enter";
      sequence="";
    }
    View button=actions.get(key);
    if(button==null || !button.isShown() || !button.isEnabled()) return false;
    if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0) button.performClick();
    return true;
  }
}
