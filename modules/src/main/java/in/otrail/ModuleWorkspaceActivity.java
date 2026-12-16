package in.otrail;

import android.app.Activity;
import android.app.ActivityGroup;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import in.otrail.extensions.cls.NormalizedButton;
import java.util.ArrayList;

/** Embeds a separate existing ModuleActivity per pane, preserving each module's Host identity. */
@SuppressWarnings("deprecation")
public final class ModuleWorkspaceActivity extends ActivityGroup {
  private final ArrayList<LinearLayout> panes = new ArrayList<>();
  private final ArrayList<View> handles = new ArrayList<>();
  private final ArrayList<TextView> headings = new ArrayList<>();
  private LinearLayout strip;
  private String[] ids;
  private float[] weights;
  private int focused;
  private float[] typingWeights;
  private Runnable dismissKeyboard;
  private int keyboardHeight;
  private int bottomInset;

  void showKeyboardFor(View editor, Runnable dismiss) {
    for (View current=editor; current!=null; ) {
      int index=panes.indexOf(current);
      if(index>=0){
        dismissKeyboard=dismiss;
        typingWeights=PaneSizes.typingShares(weights,index);
        focus(index);
        layoutPanes();
        return;
      }
      current=current.getParent() instanceof View parent ? parent : null;
    }
  }
  void keyboardHeight(int height) {
    keyboardHeight=height;
    LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)strip.getLayoutParams();
    int margin=Math.max(0,height-bottomInset);
    if(lp.bottomMargin!=margin){lp.bottomMargin=margin;strip.setLayoutParams(lp);}
  }
  void keyboardHidden() {
    dismissKeyboard=null;
    typingWeights=null;
    keyboardHeight(0);
    layoutPanes();
  }
  private float[] currentShares(){return typingWeights==null?weights:typingWeights;}

  private String noteFile, noteContext;
  public ModuleWorkspaceActivity() { super(false); } // All visible children receive resume/pause.

  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    ids = getIntent().getStringArrayExtra("ids");
    String[] names = getIntent().getStringArrayExtra("names");
    if (ids == null || ids.length < 2 || ids.length > 3 || names == null || names.length != ids.length) {
      finish(); return;
    }
    weights = state == null ? null : state.getFloatArray("shares");
    if (weights == null || weights.length != ids.length) {
      weights = new float[ids.length]; java.util.Arrays.fill(weights, 1f);
    }
    focused = state == null ? getIntent().getIntExtra("focus", 0) : state.getInt("focused", 0);
    noteFile = getIntent().getStringExtra("noteFile");
    noteContext = getIntent().getStringExtra("noteContext");
    strip = new LinearLayout(this);
    LinearLayout workspace = new LinearLayout(this);
    workspace.setOrientation(LinearLayout.VERTICAL);
    workspace.setFocusableInTouchMode(true);
    workspace.addView(strip, new LinearLayout.LayoutParams(-1, 0, 1));
    workspace.setOnApplyWindowInsetsListener((view, insets) -> {
      android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars()
          | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
      bottomInset=edges.bottom;keyboardHeight(keyboardHeight);
      view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
      return WindowInsets.CONSUMED;
    });
    setContentView(workspace);
    if (android.os.Build.VERSION.SDK_INT >= 33) registerWorkspaceBack();
    for (int i = 0; i < ids.length; i++) {
      LinearLayout pane = new LinearLayout(this);
      pane.setOrientation(LinearLayout.VERTICAL);
      TextView heading = new TextView(this);
      heading.setSingleLine(); heading.setText(names[i]); heading.setPadding(dp(8),0,0,0);
      heading.setGravity(Gravity.CENTER_VERTICAL);
      final int index = i;
      heading.setOnClickListener(v -> {if(dismissKeyboard!=null)dismissKeyboard.run();focus(panes.indexOf(pane));});
      LinearLayout caption = new LinearLayout(this);
      if(i==0){
        Button exit = new NormalizedButton(this);
        exit.setText("←"); exit.setPadding(0,0,0,0);
        exit.setContentDescription("Return to modules"); exit.setOnClickListener(v->finish());
        caption.addView(exit,new LinearLayout.LayoutParams(dp(40),-1));
      }
      heading.setOnLongClickListener(v->{java.util.Arrays.fill(currentShares(),1f);layoutPanes();return true;});
      Button close = new NormalizedButton(this);
      close.setText("×"); close.setPadding(0,0,0,0);
      close.setContentDescription("Close section " + names[i]);
      close.setOnClickListener(v -> closePane(panes.indexOf(pane)));
      caption.addView(close,new LinearLayout.LayoutParams(dp(40),-1));
      caption.addView(heading,new LinearLayout.LayoutParams(0,-1,1));
      pane.addView(caption, new LinearLayout.LayoutParams(-1,dp(32)));
      panes.add(pane); headings.add(heading); strip.addView(pane);
      Intent child = new Intent(this,ModuleActivity.class).putExtra("id",ids[i]);
      if ("mod13".equals(ids[i]) && noteFile != null) {
        child.putExtra("quickNote", true)
            .putExtra("noteFile", noteFile)
            .putExtra("noteContext", noteContext);
      }
      Window window = getLocalActivityManager().startActivity(ids[i],child);
      if (window != null && !isFinishing())
        pane.addView(window.getDecorView(),new LinearLayout.LayoutParams(-1,0,1));
      if (i+1 < ids.length) {
        View handle = new View(this);
        handle.setBackgroundColor(0xff287b84);
        handle.setContentDescription("Resize " + names[i] + " and " + names[i+1]);

        handles.add(handle); strip.addView(handle);
      }
    }
    layoutPanes(); focus(focused);
  }

  String notesScope(){return ids==null?"workspace":ids[focused];}

  private void closePane(int index) {
    if (panes.size() <= 2) { android.widget.Toast.makeText(this,"Keep at least two sections",android.widget.Toast.LENGTH_SHORT).show(); return; }
    if(dismissKeyboard!=null)dismissKeyboard.run();
    int handleIndex = index < handles.size() ? index : index - 1;
    if (handleIndex >= 0 && handleIndex < handles.size()) {
      View handle = handles.remove(handleIndex);
      if (handle.getParent() instanceof ViewGroup) ((ViewGroup) handle.getParent()).removeView(handle);
    }
    LinearLayout pane = panes.remove(index);
    if (pane.getParent() instanceof ViewGroup) ((ViewGroup) pane.getParent()).removeView(pane);
    headings.remove(index);
    java.util.ArrayList<String> nextIds = new java.util.ArrayList<>(java.util.Arrays.asList(ids));
    nextIds.remove(index);
    ids = nextIds.toArray(new String[0]);
    java.util.ArrayList<Float> nextWeights = new java.util.ArrayList<>();
    for (int i = 0; i < weights.length; i++) if (i != index) nextWeights.add(weights[i]);
    weights = new float[nextWeights.size()];
    for (int i = 0; i < nextWeights.size(); i++) weights[i] = nextWeights.get(i);
    if (focused >= panes.size()) focused = panes.size() - 1;
    layoutPanes(); focus(focused);
  }

  private boolean horizontal() {
    return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
  }
  private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
  private void layoutPanes() {
    boolean h = horizontal();
    strip.setOrientation(h ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
    for (int i=0;i<panes.size();i++)
      panes.get(i).setLayoutParams(new LinearLayout.LayoutParams(h?0:-1,h?-1:0,currentShares()[i]));
    for (View handle:handles)
      handle.setLayoutParams(new LinearLayout.LayoutParams(h?dp(12):-1,h?-1:dp(12)));
  }
  private void focus(int index) {
    boolean changed = focused != index;
    focused=index;
    if (changed) NotesOverlay.refresh(this);
    for(int i=0;i<headings.size();i++){
      headings.get(i).setTextColor(i==index?0xff71fff2:Color.WHITE);
      headings.get(i).setBackgroundColor(i==index?0xff143238:0xff171c24);
    }
  }
  private final ExtensionsSwipe extensionsSwipe = new ExtensionsSwipe();
  private Divider drag;
  @Override public boolean dispatchTouchEvent(MotionEvent e) {
    if(extensionsSwipe.visible())return extensionsSwipe.dispatch(this,e,super::dispatchTouchEvent);
    if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
      drag=null;
      for(int i=0;i<handles.size();i++){
        View h=handles.get(i);
        android.graphics.Rect hit=new android.graphics.Rect();
        if(!h.getGlobalVisibleRect(hit))continue;
        hit.inset(horizontal()?-dp(12):0,horizontal()?0:-dp(12));
        if(hit.contains((int)e.getRawX(),(int)e.getRawY())){drag=new Divider(i);break;}
      }
    }
    if(drag!=null){
      boolean handled=drag.onTouch(handles.get(drag.index),e);
      if(e.getActionMasked()==MotionEvent.ACTION_UP||e.getActionMasked()==MotionEvent.ACTION_CANCEL)drag=null;
      return handled;
    }
    if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
      android.graphics.Rect bounds = new android.graphics.Rect();
      for(int i=0;i<panes.size();i++) {
        if(panes.get(i).getGlobalVisibleRect(bounds) && bounds.contains((int)e.getRawX(),(int)e.getRawY())) {
          focus(i); break;
        }
      }
    }
    return extensionsSwipe.dispatch(this, e, super::dispatchTouchEvent);
  }
  private final class Divider implements View.OnTouchListener {
    final int index; float start, left, right;
    Divider(int index){this.index=index;}
    @Override public boolean onTouch(View view,MotionEvent e) {
      float pos=horizontal()?e.getRawX():e.getRawY();
      float[] weights=currentShares();
      switch(e.getActionMasked()){
        case MotionEvent.ACTION_DOWN:
          for(int i=0;i<panes.size();i++)
            weights[i]=Math.max(1,horizontal()?panes.get(i).getWidth():panes.get(i).getHeight());
          start=pos;left=weights[index];right=weights[index+1];
          view.getParent().requestDisallowInterceptTouchEvent(true);
          return true;
        case MotionEvent.ACTION_MOVE:
          PaneSizes.drag(weights,index,left,right,pos-start,dp(72)); for(int i=0;i<panes.size();i++){
            LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)panes.get(i).getLayoutParams();
            if(lp.weight!=weights[i]){lp.weight=weights[i];panes.get(i).setLayoutParams(lp);}
          }
          return true;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          view.getParent().requestDisallowInterceptTouchEvent(false); return true;
        default: return false;
      }
    }
  }
  @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);layoutPanes();}
  @android.annotation.TargetApi(33)
  private void registerWorkspaceBack() {
    getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
  }
  @Override public boolean dispatchKeyEvent(KeyEvent event) {
    if(extensionsSwipe.shortcut(this,event,ActionShortcuts.shellActive(this)))return true;
    if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
      if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
      return true;
    }
    return super.dispatchKeyEvent(event);
  }
  @Override public void onBackPressed(){ if(extensionsSwipe.dismiss())return;
    if(dismissKeyboard!=null){dismissKeyboard.run();return;}
    Activity child=getLocalActivityManager().getActivity(ids[focused]);
    if(child instanceof ModuleActivity && ((ModuleActivity)child).consumeModuleBack())return;
    finish();
  }
  @Override protected void onSaveInstanceState(Bundle state){
    super.onSaveInstanceState(state);state.putFloatArray("shares",weights);state.putInt("focused",focused);
  }
  @Override public void onWindowFocusChanged(boolean focus){
    super.onWindowFocusChanged(focus); if(focus)extensionsSwipe.installEdge(this);
    if(focus && getWindow().getInsetsController()!=null){
      getWindow().getInsetsController().setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
      getWindow().getInsetsController().hide(WindowInsets.Type.statusBars());
      getWindow().getInsetsController().show(WindowInsets.Type.navigationBars());
    }
  }
}
