package in.otrail;

import android.app.*;
import android.os.*;
import android.view.*;
import android.view.inputmethod.*;
import android.view.inspector.WindowInspector;
import android.webkit.WebView;
import android.widget.*;
import in.otrail.modules.KeyboardState;
import in.otrail.modules.KeyboardV1;
import java.util.*;

/** Routes focused editors in app-owned activity and dialog windows to the active KB. */
final class AppKeyboard implements Application.ActivityLifecycleCallbacks {
  private boolean hardware;
  private android.hardware.input.InputManager inputManager;
  private final Set<Dock> docks=Collections.newSetFromMap(new WeakHashMap<>());
  private final Handler main=new Handler(Looper.getMainLooper());
  private final Set<View> observed=Collections.newSetFromMap(new WeakHashMap<>());
  private final Runnable scan=this::scan;
  private void schedule(){main.removeCallbacks(scan);main.post(scan);}
  private void scan(){
    for(View root:WindowInspector.getGlobalWindowViews()){
      if(!observed.add(root))continue;
      ActionShortcuts.attach(root);
      if(!(root instanceof FrameLayout frame) ||
          !(root.findViewById(android.R.id.content) instanceof FrameLayout content))continue;
      if(root.getLayoutParams() instanceof WindowManager.LayoutParams lp){
        lp.flags|=WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        root.getContext().getSystemService(WindowManager.class).updateViewLayout(root,lp);
      }
      Dock dock=new Dock(frame,content);
      docks.add(dock);
      root.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus->{schedule();dock.update();});
      root.getViewTreeObserver().addOnGlobalFocusChangeListener((old,current)->root.post(dock::update));
      root.getViewTreeObserver().addOnPreDrawListener(()->{dock.update();return true;});
      dock.update();
    }
  }
  public void onActivityCreated(Activity a,Bundle b){
    a.getWindow().getDecorView().setTag(R.id.shortcut_owner,a);
    a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
    if(inputManager==null){
      android.content.Context app=a.getApplicationContext();
      inputManager=app.getSystemService(android.hardware.input.InputManager.class);
      if(inputManager!=null)inputManager.registerInputDeviceListener(new android.hardware.input.InputManager.InputDeviceListener(){
        private void refresh(){
          hardware=KeyboardState.hardwareKeyboard(app);
          KeyboardState.metric(app);
          for(Dock dock:docks) dock.update();
        }
        public void onInputDeviceAdded(int id){refresh();}
        public void onInputDeviceChanged(int id){refresh();}
        public void onInputDeviceRemoved(int id){refresh();}
      },main);
      hardware=KeyboardState.hardwareKeyboard(app);
      KeyboardState.metric(app);
    }
  }
  public void onActivityResumed(Activity a){schedule();a.getWindow().getDecorView().post(this::schedule);}
  public void onActivityPaused(Activity a){}
  public void onActivityStarted(Activity a){}
  public void onActivityStopped(Activity a){}
  public void onActivityDestroyed(Activity a){}
  public void onActivitySaveInstanceState(Activity a,Bundle b){}

  private final class Dock implements KeyboardV1.Target {
    final FrameLayout root,content;
    View editor,keys,body;
    ModuleWorkspaceActivity workspace;
    String version="";
    int padding;
    boolean pending,blocked;
    long nextWebProbe;
    Dock(FrameLayout root,FrameLayout content){this.root=root;this.content=content;}
    void update(){
      if(!root.hasWindowFocus())return;
      if(hardware) {
        if(blocked && editor==null)return;
        blocked=true;
        InputMethodManager ime=root.getContext().getSystemService(InputMethodManager.class);
        if(ime!=null)ime.hideSoftInputFromWindow(root.getWindowToken(),0);
        hide();
        return;
      }
      blocked=false;
      View focus=root.findFocus();
      if(focus instanceof EditText text){
        // Some screens already provide an embedded terminal/preview keyboard.
        if(text.getContext() instanceof ModuleActivity module && "mod14".equals(module.getIntent().getStringExtra("id"))){hide();return;}
        if(!text.getShowSoftInputOnFocus() && focus!=editor){hide();return;}
      }else if(!(focus instanceof WebView) && (focus==null || !focus.onCheckIsTextEditor())){
        hide();return;
      }else if(focus instanceof WebView web && ((!web.onCheckIsTextEditor() &&
          web.getHitTestResult().getType()!=WebView.HitTestResult.EDIT_TEXT_TYPE) ||
          web.getSettings().getBlockNetworkLoads())){hide();return;}
      if(editor==focus)return;
      if(focus instanceof WebView && SystemClock.uptimeMillis()<nextWebProbe)return;
      hide();editor=focus;
      if(!pending){pending=true;root.post(this::show);}
    }
    void show(){
      pending=false;
      View target=editor;
      if(target==null || !target.isAttachedToWindow() || target!=root.findFocus())return;
      ModuleStore store=new ModuleStore(root.getContext());
      String active=store.active(KeyboardHost.ID);
      if(active.isEmpty())return;
      if(target instanceof WebView){
        EditorInfo info=new EditorInfo();
        if((target.onCreateInputConnection(info)==null || info.inputType==0) &&
            ((WebView)target).getHitTestResult().getType()!=WebView.HitTestResult.EDIT_TEXT_TYPE){
          editor=null;nextWebProbe=SystemClock.uptimeMillis()+180;return;
        }
      }
      try{
        if(keys==null || !active.equals(version)){keys=KeyboardHost.create(root.getContext(),this);version=active;}
        keys.setTag(R.id.map_icon_artwork,true);
        if(keys instanceof android.view.ViewGroup group)group.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        body=content.getChildAt(0);
        if(body!=null)padding=body.getPaddingBottom();
        if(body!=null && body.getContext() instanceof ModuleWorkspaceActivity owner
            && owner.getWindow().getDecorView()==root){
          workspace=owner;
          owner.showKeyboardFor(target,()->{
            View workspaceRoot=body;
            hide();
            workspaceRoot.requestFocus();
          });
        }
        content.addView(keys,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        keys.removeOnLayoutChangeListener(resize);
        keys.addOnLayoutChangeListener(resize);
        resize.onLayoutChange(keys,0,0,keys.getWidth(),keys.getHeight(),0,0,0,0);
      }catch(Exception | LinkageError e){android.util.Log.w("oTraiL-KB","Cannot open active keyboard",e);}
    }
    private final View.OnLayoutChangeListener resize=(v,l,t,r,b,ol,ot,or,ob)->{
          if(v==keys && workspace!=null){workspace.keyboardHeight(b-t);return;}
          if(v==keys && body!=null && body.getPaddingBottom()!=padding+b-t)
            body.setPadding(body.getPaddingLeft(),body.getPaddingTop(),body.getPaddingRight(),padding+b-t);
        };
    void hide(){
      editor=null;
      if(keys!=null && keys.getParent()==content)content.removeView(keys);
      if(workspace!=null){workspace.keyboardHidden();workspace=null;body=null;}
      if(body!=null){body.setPadding(body.getPaddingLeft(),body.getPaddingTop(),body.getPaddingRight(),padding);body=null;}
    }
    public void text(String value){
      if(editor==null || editor!=root.findFocus())return;
      if(editor instanceof WebView){
        KeyEvent[] events=KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(value.toCharArray());
        if(events!=null){for(KeyEvent event:events)editor.dispatchKeyEvent(event);return;}
      }
      InputConnection connection=editor.onCreateInputConnection(new EditorInfo());
      if(connection!=null)connection.commitText(value,1);
    }
    public void key(int code,int meta){
      if(editor==null || editor!=root.findFocus())return;
      long now=SystemClock.uptimeMillis();
      for(int action:new int[]{KeyEvent.ACTION_DOWN,KeyEvent.ACTION_UP})
        editor.dispatchKeyEvent(new KeyEvent(now,now,action,code,0,meta));
    }
  }
}
