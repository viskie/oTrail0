package in.otrail;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.*;
import java.util.*;
import java.util.function.Predicate;

/** Left-edge drawer shared by map, module and workspace windows. */
final class ExtensionsSwipe {
  private float startX,startY;
  private long downTime;
  private boolean tracking,dragging;
  private FrameLayout overlay;
  private LinearLayout sheet;
  private View shade,edge;
  private int width;

  static boolean startsInBand(float x,int width,float density){
    return x>=0 && x<Math.min(width/3f,48*density);
  }
  static boolean opens(float right,float vertical,float slop){
    return right>slop && right>Math.abs(vertical)*1.2f;
  }
  private static int dp(Activity a,int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}

  void installEdge(Activity a){
    if(edge!=null || a.getParent()!=null)return;
    FrameLayout decor=(FrameLayout)a.getWindow().getDecorView();
    edge=new View(a);
    edge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    decor.addView(edge,new FrameLayout.LayoutParams(dp(a,24),dp(a,180),Gravity.LEFT|Gravity.CENTER_VERTICAL));
    edge.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->
        v.setSystemGestureExclusionRects(Collections.singletonList(new Rect(0,0,r-l,b-t))));
  }

  boolean dispatch(Activity a,MotionEvent e,Predicate<MotionEvent> forward){
    if(a.getParent()!=null)return forward.test(e);
    if(overlay!=null && !dragging)return forward.test(e);
    int action=e.getActionMasked();
    float x=e.getX(),y=e.getY(),dx=x-startX,dy=y-startY;
    float density=a.getResources().getDisplayMetrics().density;
    int slop=ViewConfiguration.get(a).getScaledTouchSlop();
    if(action==MotionEvent.ACTION_DOWN){
      startX=x;startY=y;downTime=e.getEventTime();
      tracking=startsInBand(x,a.getWindow().getDecorView().getWidth(),density);
    }else if(tracking || dragging){
      if(e.getPointerCount()!=1 || action==MotionEvent.ACTION_CANCEL){
        tracking=false;
        if(dragging){dismiss();return true;}
      }else{
        if(!dragging && (action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_UP)){
          if(opens(dx,dy,slop)){
            MotionEvent cancel=MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            try{forward.test(cancel);}finally{cancel.recycle();}
            dragging=true;
            show(a);
          }else if((Math.abs(dy)>slop && Math.abs(dy)>Math.abs(dx)) || dx < -slop)tracking=false;
        }
        if(dragging){
          float travel=Math.max(0,Math.min(dx,width));
          sheet.setTranslationX(travel-width);
          shade.setAlpha(travel/width);
          if(action==MotionEvent.ACTION_UP){
            tracking=false;dragging=false;
            if(travel>=Math.min(width/3f,64*density) ||
                (travel>2*slop && travel/Math.max(1,e.getEventTime()-downTime)>.35f*density)){
              sheet.animate().translationX(0).setDuration(140).start();
              shade.animate().alpha(1).setDuration(140).start();
            }else dismiss();
          }
          return true;
        }
        if(action==MotionEvent.ACTION_UP)tracking=false;
      }
    }
    return forward.test(e);
  }

  /** Opens the drawer without a swipe. Used by the floating module actions. */
  void open(Activity a){
    if(overlay!=null || a.getParent()!=null)return;
    show(a);
  }

  boolean shortcut(Activity a,android.view.KeyEvent event,boolean shell){
    int mods=android.view.KeyEvent.META_CTRL_ON|(shell?android.view.KeyEvent.META_ALT_ON:0);
    if(!event.hasModifiers(mods))return false;
    if(event.getKeyCode()==android.view.KeyEvent.KEYCODE_SLASH || event.getKeyCode()==android.view.KeyEvent.KEYCODE_NUMPAD_DIVIDE){
      if(event.getAction()==android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount()==0)open(a);
      return true;
    }
    return shell && ActionShortcuts.shellAction(a,event);
  }

  boolean visible(){return overlay!=null;}

  boolean dismiss(){
    if(overlay==null)return false;
    ((FrameLayout)overlay.getParent()).removeView(overlay);
    overlay=null;sheet=null;shade=null;dragging=false;tracking=false;
    return true;
  }

  private void show(Activity a){
    FrameLayout decor=(FrameLayout)a.getWindow().getDecorView();
    overlay=new FrameLayout(a);overlay.setId(R.id.extensions_drawer);
    shade=new View(a);shade.setBackgroundColor(0x99000000);shade.setOnClickListener(v->dismiss());
    overlay.addView(shade);
    width=Math.min(dp(a,340),Math.max(1,Math.round(decor.getWidth()*.84f)));
    sheet=new LinearLayout(a);sheet.setOrientation(LinearLayout.VERTICAL);
    sheet.setClickable(true);sheet.setBackground(AppStyle.canvas());
    sheet.setPadding(dp(a,12),dp(a,12),dp(a,12),dp(a,12));
    overlay.addView(sheet,new FrameLayout.LayoutParams(width,-1,Gravity.LEFT));
    LinearLayout header=new LinearLayout(a);header.setGravity(Gravity.CENTER_VERTICAL);sheet.addView(header);
    TextView title=label(a,"Installed modules");title.setTextSize(18);
    header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
    button(a,header,"Close",this::dismiss);
    ScrollView scroll=new ScrollView(a);sheet.addView(scroll);
    LinearLayout list=new LinearLayout(a);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);
    decor.addView(overlay);
    ModuleStore store=new ModuleStore(a);
    list.addView(label(a,"Loading…"));
    new Thread(()->{
      try{
        Map<String,SignedModuleCatalog.Release> installed=new LinkedHashMap<>();
        for(SignedModuleCatalog.Release r:store.catalog(false)){
          if(store.installed(r) && (!installed.containsKey(r.id()) || r.version().equals(store.active(r.id()))))
            installed.put(r.id(),r);
        }
        a.runOnUiThread(()->{
          if(!list.isAttachedToWindow())return;
          list.removeAllViews();
          if(installed.isEmpty())list.addView(label(a,"No installed modules"));
          for(SignedModuleCatalog.Release r:installed.values()){
            boolean active=r.version().equals(store.active(r.id()));
            LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);list.addView(row);
            row.addView(label(a,r.name()+" · "+r.version()),new LinearLayout.LayoutParams(0,-2,1));
            row.setMinimumHeight(dp(a,48));
            row.setFocusable(true);
            row.setContentDescription((active?"Open ":"Activate and open ")+r.name()+" "+r.version());
            row.setOnClickListener(v->{
              dismiss();
              Intent launch=new Intent(a,ModuleActivity.class).putExtra("id",r.id());
              if(active){a.startActivity(launch);return;}
              new Thread(()->{
                try{store.activate(r);a.runOnUiThread(()->{if(!a.isDestroyed()&&!a.isFinishing())a.startActivity(launch.putExtra("activated",true));});}
                catch(Exception error){a.runOnUiThread(()->Toast.makeText(a,error.toString(),Toast.LENGTH_LONG).show());}
              },"activate-module").start();
            });
            if(active)button(a,row,"Deactivate",()->{store.deactivate(r.id());dismiss();});
          }
        });
      }catch(Exception error){a.runOnUiThread(()->{list.removeAllViews();list.addView(label(a,error.toString()));});}
    },"installed-modules").start();
  }
  private static TextView label(Activity a,String text){
    TextView v=new TextView(a);v.setTextColor(Color.WHITE);v.setText(text);return v;
  }
  private static void button(Activity a,LinearLayout row,String name,Runnable action){
    Button b=new Button(a);AppStyle.button(b);b.setText(name);b.setOnClickListener(v->action.run());row.addView(b);
  }
}
