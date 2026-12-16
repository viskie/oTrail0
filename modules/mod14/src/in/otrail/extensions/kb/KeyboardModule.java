package in.otrail.extensions.kb;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import in.otrail.UiConfig;
import in.otrail.extensions.cls.NormalizedButton;
import in.otrail.modules.KeyboardV1;
import in.otrail.modules.ModuleV1;
import java.util.ArrayList;
import java.util.List;

/** Compact oTraiL keyboard: same key layout as the Debian Shell keypad, usable by any host. */
public final class KeyboardModule implements ModuleV1,KeyboardV1 {
  private static final int KEY_NORMAL=0,KEY_MOD=1,KEY_ACTION=2,KEY_ACTIVE=3;
  private static final int ROW_HEIGHT_DP=31;
  private static final String[] SPECIALS={"-","=","[","]",";","/","{","}","*"};
  private Context context;
  private LinearLayout rows;
  private boolean caps,symbols,ctrl;

  @Override public String id(){return "mod14";}

  @Override public View create(Activity activity,Host host) throws Exception {
    LinearLayout root=new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(activity,10),dp(activity,8),dp(activity,10),dp(activity,8));
    root.setBackgroundColor(UiConfig.MODULE_BACKGROUND);

    TextView title=new TextView(activity);
    title.setText("oTraiL KB");
    title.setTextSize(22);
    title.setTextColor(UiConfig.MODULE_TEXT);
    title.setTypeface(Typeface.create(UiConfig.STATUS_FONT,Typeface.BOLD));
    root.addView(title);

    TextView note=new TextView(activity);
    note.setText("The shell keypad is now a module. Enable oTraiL KB once in Android keyboard settings to use it in every app and module. Android does not allow an app to switch the system keyboard silently.");
    note.setTextSize(12);
    note.setTextColor(UiConfig.MODULE_MUTED);
    note.setPadding(0,dp(activity,4),0,dp(activity,8));
    root.addView(note);

    EditText preview=new EditText(activity);
    preview.setHint("Test the keyboard here");
    preview.setSingleLine(true);
    preview.setTextColor(UiConfig.MODULE_TEXT);
    preview.setHintTextColor(UiConfig.MODULE_MUTED);
    preview.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    root.addView(preview,new LinearLayout.LayoutParams(-1,dp(activity,42)));

    final View[] keyboard=new View[1];
    Button enable=button(activity,"Open keyboard settings",()->{
      try{activity.startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));}
      catch(Exception error){toast(activity,"Open Settings › System › Languages & input");}
    });
    Button picker=button(activity,"Choose keyboard",()->{
      try{
        InputMethodManager manager=(InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if(manager!=null)manager.showInputMethodPicker();
      }catch(Exception error){toast(activity,"Open keyboard settings first");}
    });
    root.addView(enable);
    root.addView(picker);
    keyboard[0]=host.keyboard(activity,new FieldTarget(preview));
    root.addView(keyboard[0],new LinearLayout.LayoutParams(-1,-2));

    ScrollView scroll=new ScrollView(activity);
    scroll.addView(root);
    return scroll;
  }

  @Override public View createKeyboard(Context context,Target target){
    this.context=context;
    caps=false;symbols=false;ctrl=false;
    LinearLayout panel=new TouchPanel(context);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(dp(context,3),dp(context,2),dp(context,3),dp(context,2));
    GradientDrawable background=new GradientDrawable();
    background.setColor(UiConfig.MODULE_SURFACE);
    background.setCornerRadius(dp(context,10));
    background.setStroke(dp(context,1),UiConfig.MODULE_DIVIDER);
    panel.setBackground(background);
    rows=new LinearLayout(context);
    rows.setOrientation(LinearLayout.VERTICAL);
    panel.addView(rows,new LinearLayout.LayoutParams(-1,-2));
    build(target);
    return panel;
  }

  @Override public void close(){stopRepeat();context=null;rows=null;}

  private void build(Target target){
    if(rows==null)return;
    rows.removeAllViews();
    addUtilityRow(target);
    if(symbols){
      addTextRow(target,"~!@#$%^&*()");
      addTextRow(target,"-_=+[]{}\\|");
      addTextRow(target,";:'\"<>/?.,");
      addTextRow(target,"`€£§°±×÷©®");
      addBottomRow(target,true);
    }else{
      addTextRow(target,"1234567890");
      addLetterRow(target,"qwertyuiop");
      addLetterRow(target,"asdfghjkl");
      addShiftRow(target);
      addSpecialRow(target);
      addBottomRow(target,false);
    }
  }

  private void addUtilityRow(Target target){
    LinearLayout row=newRow();
    key(row,"ESC",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_ESCAPE,0));
    key(row,"TAB",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_TAB,0));
    key(row,"^C",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_C,KeyEvent.META_CTRL_ON));
    key(row,"^D",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_D,KeyEvent.META_CTRL_ON));
    key(row,"^L",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_L,KeyEvent.META_CTRL_ON));
    key(row,"←",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_DPAD_LEFT,0));
    key(row,"↑",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_DPAD_UP,0));
    key(row,"↓",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_DPAD_DOWN,0));
    key(row,"→",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_DPAD_RIGHT,0));
    addRow(row);
  }

  private void addTextRow(Target target,String text){
    LinearLayout row=newRow();
    for(int i=0;i<text.length();i++){
      final String value=String.valueOf(text.charAt(i));
      key(row,value,1,KEY_NORMAL,()->type(target,value));
    }
    addRow(row);
  }

  private void addLetterRow(Target target,String letters){
    LinearLayout row=newRow();
    for(int i=0;i<letters.length();i++){
      final char lower=letters.charAt(i);
      final String value=caps?String.valueOf(Character.toUpperCase(lower)):String.valueOf(lower);
      key(row,value,1,KEY_NORMAL,()->type(target,value));
    }
    addRow(row);
  }

  private void addShiftRow(Target target){
    LinearLayout row=newRow();
    key(row,"CAPS",1.5f,caps?KEY_ACTIVE:KEY_MOD,()->{
      caps=!caps;build(target);
    });
    for(int i=0;i<"zxcvbnm".length();i++){
      final char lower="zxcvbnm".charAt(i);
      final String value=caps?String.valueOf(Character.toUpperCase(lower)):String.valueOf(lower);
      key(row,value,1,KEY_NORMAL,()->type(target,value));
    }
    key(row,",",1,KEY_NORMAL,()->type(target,","));
    key(row,".",1,KEY_NORMAL,()->type(target,"."));
    key(row,"?",1,KEY_NORMAL,()->type(target,"?"));
    addRow(row);
  }

  private void addSpecialRow(Target target){
    LinearLayout row=newRow();
    for(final String special:SPECIALS)key(row,special,1,KEY_NORMAL,()->target.text(special));
    addRow(row);
  }

  private void addBottomRow(Target target,boolean symbolsLayer){
    LinearLayout row=newRow();
    key(row,symbolsLayer?"ABC":"?123",1,KEY_MOD,()->{
      symbols=!symbols;ctrl=false;build(target);
    });
    key(row,"CTRL",1,ctrl?KEY_ACTIVE:KEY_MOD,()->{
      ctrl=!ctrl;build(target);
    });
    if(!symbolsLayer)key(row,"'",1,KEY_NORMAL,()->target.text("'"));
    key(row,"SPACE",3,KEY_MOD,()->target.text(" "));
    key(row,"⌫",1,KEY_MOD,()->target.key(KeyEvent.KEYCODE_DEL,0));
    key(row,"ENTER",2,KEY_ACTION,()->target.key(KeyEvent.KEYCODE_ENTER,0));
    addRow(row);
  }

  private LinearLayout newRow(){
    LinearLayout row=new LinearLayout(context);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    return row;
  }

  private void addRow(LinearLayout row){
    rows.addView(row,new LinearLayout.LayoutParams(-1,dp(context,ROW_HEIGHT_DP)));
  }

  /** One key. A subclass of the shared button class keeps the compact key look. */
  private final class KeyButton extends NormalizedButton {
    final int kind;
    KeyButton(String label,int kind,Runnable action){
      super(context);
      this.kind=kind;
      setText(label);
      setOnClickListener(view->action.run());
      applyStyle(UiConfig.STYLE_BUTTON_KEY);
    }
    @Override protected int backgroundColor(){return keyColor(kind);}
    @Override protected int strokeColor(){return kind==KEY_NORMAL?UiConfig.MODULE_DIVIDER:keyColor(kind);}
    @Override protected int cornerRadiusDp(){return 5;}
    @Override protected int textColor(){return kind==KEY_MOD?UiConfig.MODULE_TEXT:0xff000000;}
    @Override protected float textSizeSp(){return 11;}
    @Override protected boolean ripple(){return true;}
    @Override protected int rippleColor(){return kind==KEY_NORMAL?0x33000000:0x55ffffff;}
  }

  private void key(LinearLayout row,String label,float weight,int kind,Runnable action){
    NormalizedButton key=new KeyButton(label,kind,action);
    key.setSingleLine(true);
    LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,weight);
    params.setMargins(dp(context,1),dp(context,1),dp(context,1),dp(context,1));
    row.addView(key,params);
  }

  /** Resolve each new finger against the actual key bounds, including their gutters. */
  private final class TouchPanel extends LinearLayout {
    private final android.util.SparseArray<Button> held=new android.util.SparseArray<>();
    private int repeatPointer=-1;
    TouchPanel(Context context){super(context);}

    @Override public boolean onInterceptTouchEvent(MotionEvent event){return true;}

    private Button nearest(float x,float y){
      LinearLayout grid=(LinearLayout)getChildAt(0);
      // Modifier actions can replace the rows between two downs in the same frame.
      if(grid.isLayoutRequested() && grid.getWidth()>0){
        grid.measure(MeasureSpec.makeMeasureSpec(grid.getWidth(),MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
        grid.layout(grid.getLeft(),grid.getTop(),grid.getRight(),grid.getTop()+grid.getMeasuredHeight());
      }
      x-=grid.getLeft();y-=grid.getTop();
      Button best=null;
      float bestDistance=Float.POSITIVE_INFINITY;
      for(int i=0;i<grid.getChildCount();i++){
        LinearLayout row=(LinearLayout)grid.getChildAt(i);
        for(int j=0;j<row.getChildCount();j++){
          Button key=(Button)row.getChildAt(j);
          float distance=KeyGeometry.distanceSquared(x-row.getLeft(),y-row.getTop(),
              key.getLeft(),key.getTop(),key.getRight(),key.getBottom());
          if(distance<bestDistance){best=key;bestDistance=distance;}
        }
      }
      return best;
    }

    @Override public boolean onTouchEvent(MotionEvent event){
      int action=event.getActionMasked(), index=event.getActionIndex(), id=event.getPointerId(index);
      if(action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_POINTER_DOWN){
        if(action==MotionEvent.ACTION_DOWN)clearTouches();
        getParent().requestDisallowInterceptTouchEvent(true);
        Button key=nearest(event.getX(index),event.getY(index));
        if(key!=null){
          held.put(id,key);
          key.setPressed(true);
          if(haptic())key.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
          key.performClick();
          if("⌫".contentEquals(key.getText())){
            repeatPointer=id;
            startRepeat(key,()->key.performClick());
          }
        }
      }else if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP){
        Button key=held.get(id);
        held.remove(id);
        if(key!=null && held.indexOfValue(key)<0)key.setPressed(false);
        if(repeatPointer==id){stopRepeat();repeatPointer=-1;}
      }else if(action==MotionEvent.ACTION_CANCEL)clearTouches();
      return true;
    }

    private void clearTouches(){
      if(repeatPointer!=-1)stopRepeat();
      repeatPointer=-1;
      for(int i=0;i<held.size();i++)held.valueAt(i).setPressed(false);
      held.clear();
    }
    @Override protected void onDetachedFromWindow(){clearTouches();super.onDetachedFromWindow();}
  }

  private Runnable repeat;
  private View repeatView;
  private void startRepeat(View view,Runnable action){
    stopRepeat();
    repeatView=view;
    repeat=()->{
      try{action.run();}catch(Throwable error){android.util.Log.w("oTraiL-KB","repeat failed",error);}
      if(repeat!=null)view.postDelayed(repeat,55);
    };
    view.postDelayed(repeat,380);
  }
  private void stopRepeat(){
    if(repeatView!=null&&repeat!=null)repeatView.removeCallbacks(repeat);
    repeat=null;repeatView=null;
  }

  private void type(Target target,String value){
    if(ctrl&&value.length()==1&&Character.isLetter(value.charAt(0))){
      ctrl=false;
      char lower=Character.toLowerCase(value.charAt(0));
      target.key(KeyEvent.KEYCODE_A+(lower-'a'),KeyEvent.META_CTRL_ON);
      build(target);
      return;
    }
    target.text(value);
  }

  private int keyColor(int kind){
    if(kind==KEY_MOD)return UiConfig.MODULE_SURFACE_ALT;
    if(kind==KEY_ACTION)return UiConfig.MODULE_ACCENT;
    if(kind==KEY_ACTIVE)return UiConfig.MODULE_ACCENT_ALT;
    return UiConfig.TERMINAL_KEY_BACKGROUND;
  }

  private boolean haptic(){
    return context!=null&&context.getSharedPreferences("kb",0).getBoolean("haptic",true);
  }

  private Button button(Activity activity,String text,Runnable action){
    NormalizedButton button=new NormalizedButton(activity) {
      @Override protected void style(int code){
        setTextSize(12);
        setTextColor(UiConfig.MODULE_TEXT);
        GradientDrawable frame=new GradientDrawable();
        frame.setColor(UiConfig.MODULE_SURFACE_ALT);
        frame.setCornerRadius(dp(getContext(),7));
        frame.setStroke(dp(getContext(),1),UiConfig.MODULE_ACCENT);
        setBackground(frame);
      }
    };
    button.setText(text);
    button.applyStyle(UiConfig.STYLE_BUTTON_CHIP);
    button.setOnClickListener(v->action.run());
    return button;
  }

  private void toast(Activity activity,String message){
    android.widget.Toast.makeText(activity,message,android.widget.Toast.LENGTH_LONG).show();
  }

  private static int dp(Context context,int value){
    return Math.round(value*context.getResources().getDisplayMetrics().density);
  }

  /** Demo target used on the module's own settings screen. */
  private static final class FieldTarget implements Target {
    private final EditText field;
    FieldTarget(EditText field){this.field=field;}
    @Override public void text(String text){
      int start=Math.max(0,field.getSelectionStart()),end=Math.max(0,field.getSelectionEnd());
      if(start>end){int swap=start;start=end;end=swap;}
      field.getText().replace(start,end,text);
      field.setSelection(Math.min(field.length(),start+text.length()));
    }
    @Override public void key(int code,int meta){
      int start=Math.max(0,field.getSelectionStart()),end=Math.max(0,field.getSelectionEnd());
      if(start>end){int swap=start;start=end;end=swap;}
      if(code==KeyEvent.KEYCODE_DEL){
        if(start!=end)field.getText().delete(start,end);
        else if(start>0)field.getText().delete(start-1,start);
        return;
      }
      if(code==KeyEvent.KEYCODE_ENTER){text("\n");return;}
      if(code==KeyEvent.KEYCODE_DPAD_LEFT){field.setSelection(Math.max(0,start-1));return;}
      if(code==KeyEvent.KEYCODE_DPAD_RIGHT){field.setSelection(Math.min(field.length(),end+1));return;}
      if(code==KeyEvent.KEYCODE_MOVE_HOME){field.setSelection(0);return;}
      if(code==KeyEvent.KEYCODE_MOVE_END){field.setSelection(field.length());return;}
    }
  }
}
