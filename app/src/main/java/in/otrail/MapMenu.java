package in.otrail;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.*;
import android.widget.*;

/** In-app collapsible navigation, with a transparent floating icon-and-label list. */
final class MapMenu extends FrameLayout {
  private final Activity activity;private final FrameLayout shade;private final LinearLayout panel;
  private final android.util.SparseArray<View> shortcuts=new android.util.SparseArray<>();
  MapMenu(Activity a,boolean history,Runnable tracker,Runnable places,Runnable stops,Runnable journeys,Runnable navigationHistory,Runnable religiousDirectory,Runnable modules,Runnable settings,Runnable updates,Runnable historicalTrails,Runnable mediaSync){super(a);activity=a;setElevation(dp(9));
    ImageButton trigger=new ImageButton(a);trigger.setTag(R.id.map_icon_artwork,Boolean.TRUE);trigger.setContentDescription("Open navigation menu (+)");trigger.setTooltipText("Navigation menu (+)");trigger.setImageDrawable(new Hamburger());trigger.setColorFilter(UiConfig.LOCATE_LOGO_COLOR);trigger.setScaleType(ImageView.ScaleType.FIT_CENTER);
    int inset=dp(Math.round((UiConfig.LOCATE_SIZE_DP-28*UiConfig.LOCATE_VISUAL_SCALE)/2));trigger.setPadding(inset,inset,inset,inset);trigger.setBackground(NeonBorderDrawable.menuIcon(trigger,UiConfig.LOCATE_BORDER_COLOR));
    LayoutParams iconPosition=new LayoutParams(dp(UiConfig.LOCATE_SIZE_DP),dp(UiConfig.LOCATE_SIZE_DP),Gravity.TOP|Gravity.START);iconPosition.setMargins(dp(10),dp(10),0,0);addView(trigger,iconPosition);
    shade=new FrameLayout(a);shade.setId(R.id.map_menu_panel);shade.setBackgroundColor(Color.TRANSPARENT);shade.setVisibility(GONE);shade.setOnClickListener(v->closeIfOpen());addView(shade,new LayoutParams(-1,-1));
    ScrollView scroll=new ScrollView(a);scroll.setFillViewport(true);scroll.setBackgroundColor(Color.TRANSPARENT);scroll.setOnClickListener(v->{});scroll.setClickable(true);shade.addView(scroll,new LayoutParams(dp(260),-1,Gravity.START));
    panel=new LinearLayout(a);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(8),dp(8),dp(8),dp(8));scroll.addView(panel,new ScrollView.LayoutParams(-1,-1));
    TextView heading=new TextView(a);heading.setText("Navigation");AppStyle.text(heading);heading.setTextSize(18);heading.setTextColor(UiConfig.ORANGE);heading.setShadowLayer(dp(3),0,dp(1),Color.BLACK);panel.addView(heading);
    add('c',"Collapse menu",android.R.drawable.ic_menu_close_clear_cancel,UiConfig.MENU_ICON_COLLAPSE_COLOR,()->closeIfOpen());
    add('t',UiConfig.text("tracker"),android.R.drawable.ic_menu_mylocation,UiConfig.MENU_ICON_TRACKER_COLOR,tracker);
    add('p',UiConfig.text("places"),android.R.drawable.ic_menu_mapmode,UiConfig.MENU_ICON_PLACES_COLOR,places);
    add('s',UiConfig.text("stops"),android.R.drawable.ic_menu_myplaces,UiConfig.MENU_ICON_STOPS_COLOR,stops);
    add('h',history?UiConfig.text("live"):UiConfig.text("history"),android.R.drawable.ic_menu_recent_history,UiConfig.MENU_ICON_JOURNEYS_COLOR,journeys);
    add('j',"Historical trails",android.R.drawable.ic_menu_upload,UiConfig.MENU_ICON_HISTORICAL_COLOR,historicalTrails);
    add('n',"Navigation history",android.R.drawable.ic_menu_directions,UiConfig.MENU_ICON_NAVIGATION_HISTORY_COLOR,navigationHistory);
    add('r',"Religious places",android.R.drawable.ic_menu_compass,UiConfig.MENU_ICON_RELIGIOUS_COLOR,religiousDirectory);
    add('m',UiConfig.text("modules_title"),android.R.drawable.ic_menu_manage,UiConfig.MENU_ICON_SETTINGS_COLOR,modules);
    add('e',UiConfig.text("settings"),android.R.drawable.ic_menu_preferences,UiConfig.MENU_ICON_SETTINGS_COLOR,settings);
    add('u',"App updates",android.R.drawable.stat_sys_download_done,UiConfig.MENU_ICON_UPDATES_COLOR,updates);
    add('y',"Sync media",android.R.drawable.ic_menu_rotate,UiConfig.MENU_ICON_HISTORICAL_COLOR,mediaSync);
    trigger.setOnClickListener(v->{shade.setVisibility(VISIBLE);shade.bringToFront();});
  }
  private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
  private void add(char key,String label,int icon,int iconColor,Runnable action){
    LinearLayout row=new LinearLayout(activity);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(UiConfig.BUTTON_HORIZONTAL_PADDING_DP),dp(UiConfig.BUTTON_VERTICAL_PADDING_DP),dp(UiConfig.BUTTON_HORIZONTAL_PADDING_DP),dp(UiConfig.BUTTON_VERTICAL_PADDING_DP));label=label+"("+key+")";row.setContentDescription(label);shortcuts.put(KeyEvent.KEYCODE_A+key-'a',row);row.setFocusable(true);
    row.setBackground(new PurpleButtonDrawable());
    ImageView image=new ImageView(activity);image.setImageResource(icon);image.setColorFilter(iconColor);image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);LinearLayout.LayoutParams imageSize=new LinearLayout.LayoutParams(dp(28),dp(28));imageSize.setMargins(0,0,dp(10),0);row.addView(image,imageSize);
    TextView text=new TextView(activity);text.setText(label);AppStyle.text(text);text.setTextColor(UiConfig.BUTTON_LABEL);text.setTextSize(UiConfig.BUTTON_SIZE_SP);text.setTypeface(Typeface.create(UiConfig.BUTTON_FONT,UiConfig.BUTTON_FONT_STYLE));text.setShadowLayer(dp(3),0,dp(1),Color.BLACK);row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
    LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.setMargins(0,dp(2),0,dp(2));panel.addView(row,p);row.setOnClickListener(v->{closeIfOpen();action.run();});
  }
  boolean shortcut(KeyEvent event,boolean shell){
    int mods=KeyEvent.META_CTRL_ON|(shell?KeyEvent.META_ALT_ON:0);
    int code=event.getKeyCode();
    boolean plus=((code==KeyEvent.KEYCODE_PLUS || code==KeyEvent.KEYCODE_NUMPAD_ADD) && event.hasModifiers(mods))
        || (code==KeyEvent.KEYCODE_EQUALS && event.hasModifiers(mods|KeyEvent.META_SHIFT_ON));
    View row=shade.getVisibility()==VISIBLE && event.hasModifiers(mods)?shortcuts.get(code):null;
    if(!plus && row==null)return false;
    if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0){
      if(plus){if(!closeIfOpen()){shade.setVisibility(VISIBLE);shade.bringToFront();}}
      else row.performClick();
    }
    return true;
  }
  boolean closeIfOpen(){if(shade.getVisibility()!=VISIBLE)return false;shade.setVisibility(GONE);return true;}
  @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){super.onSizeChanged(w,h,oldw,oldh);if(shade.getChildCount()>0){View child=shade.getChildAt(0);LayoutParams p=(LayoutParams)child.getLayoutParams();p.width=Math.min(dp(260),Math.round(w*.82f));child.setLayoutParams(p);}}
  private static final class Hamburger extends Drawable {private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);@Override public void draw(Canvas c){Rect b=getBounds();p.setColor(UiConfig.LOCATE_LOGO_COLOR);p.setStrokeWidth(b.height()*.1f);p.setStrokeCap(Paint.Cap.ROUND);for(int i=0;i<3;i++){float y=b.top+b.height()*(.22f+i*.28f);c.drawLine(b.left+b.width()*.1f,y,b.right-b.width()*.1f,y,p);}}@Override public int getIntrinsicWidth(){return 28;}@Override public int getIntrinsicHeight(){return 28;}@Override public void setAlpha(int alpha){p.setAlpha(alpha);invalidateSelf();}@Override public void setColorFilter(ColorFilter f){p.setColorFilter(f);invalidateSelf();}@Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}}
}
