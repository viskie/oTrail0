package in.otrail;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.*;
import android.webkit.WebView;
import android.widget.*;
import java.util.WeakHashMap;

/** Module controls retain their bounds, state colours and click/long-click handlers. */
final class ModuleAppearance {
  static boolean applies(String id) {
    return !"mod1".equals(id) && !"mod4".equals(id);
  }
  static boolean purpleModule(String id) {
    return "mod3".equals(id) || "mod11".equals(id) || "mod13".equals(id);
  }
  static void attachHost(android.app.Activity activity) {
    if (!(activity instanceof ModuleActivity))
      attach(activity.getWindow().getDecorView(),true);
  }
  static void attach(View root,boolean purple) {
    ModuleAppearance style = new ModuleAppearance();
    root.getViewTreeObserver().addOnGlobalLayoutListener(() -> style.apply(root,purple,root));
  }
  private final WeakHashMap<Button,Boolean> styled = new WeakHashMap<>();
  private final WeakHashMap<View,android.graphics.drawable.Drawable> applied = new WeakHashMap<>();
  private void apply(View view,boolean purple,View root) {
    if(Boolean.TRUE.equals(view.getTag(R.id.map_icon_artwork)) || Boolean.TRUE.equals(view.getTag(R.id.preserve_overlay_shape)))return;
    if(view!=root && view.getContext() instanceof ModuleActivity && !(root.getContext() instanceof ModuleActivity)) return;
    if(purple && view instanceof LinearLayout row && row.isClickable()
        && row.getContext() instanceof ModuleActivity module
        && "mod13".equals(module.getIntent().getStringExtra("id"))
        && row.getChildCount()==1 && row.getChildAt(0) instanceof LinearLayout labels
        && labels.getChildCount()>0 && labels.getChildAt(0) instanceof TextView title
        && !(title instanceof EditText) && !applied.containsKey(row)){
      row.setBackground(new PurpleButtonDrawable());
      int pad=Math.round(UiConfig.BUTTON_HORIZONTAL_PADDING_DP*row.getResources().getDisplayMetrics().density);
      int vertical=Math.round(UiConfig.BUTTON_VERTICAL_PADDING_DP*row.getResources().getDisplayMetrics().density);
      row.setPadding(pad,vertical,pad,vertical);
      title.setTypeface(Typeface.create(UiConfig.BUTTON_FONT,UiConfig.BUTTON_FONT_STYLE));
      title.setTextSize(UiConfig.BUTTON_SIZE_SP);
      title.setTextColor(UiConfig.BUTTON_LABEL);
      applied.put(row,row.getBackground());
    }
    if(purple && view instanceof ImageButton icon){
      if(!applied.containsKey(icon)||applied.get(icon)!=icon.getBackground()){
        icon.setBackgroundTintList(null);icon.setBackground(new PurpleButtonDrawable());
        applied.put(icon,icon.getBackground());
      }
      return;
    }
    if (view instanceof Button b && !(b instanceof CompoundButton)) {
      if(purple){
        if(applied.containsKey(b)&&applied.get(b)==b.getBackground())return;
        AppStyle.button(b);
        // Compact keyboard rows and icon-only controls have explicit, narrow cells.
        ViewGroup.LayoutParams lp=b.getLayoutParams();
        int height=Math.max(b.getMinimumHeight(),b.getPaint().getFontMetricsInt(null)+b.getPaddingTop()+b.getPaddingBottom());
        if(lp!=null && lp.height>0 && lp.height!=height){lp.height=height;b.setLayoutParams(lp);}
        int width=lp!=null && lp.width==ViewGroup.LayoutParams.WRAP_CONTENT ? 0 : b.getWidth();
        int padding=b.getPaddingLeft();
        if(width>0) padding=Math.min(padding,Math.max(0,(width-(int)Math.ceil(b.getPaint().measureText(b.getText().toString())))/2));
        b.setPadding(padding,b.getPaddingTop(),padding,b.getPaddingBottom());
        applied.put(b,b.getBackground());
        return;
      }
      if (styled.put(b,true)!=null) return;
      b.setTypeface(Typeface.create(UiConfig.BUTTON_FONT,UiConfig.BUTTON_FONT_STYLE));
      if (b.getForeground()!=null) return;
      float density=b.getResources().getDisplayMetrics().density;
      GradientDrawable rim=new GradientDrawable(); rim.setColor(0);
      rim.setCornerRadius(10*density);
      rim.setStroke(Math.max(1,Math.round(density)),UiConfig.BUTTON_BORDER);
      b.setForeground(new RippleDrawable(ColorStateList.valueOf(UiConfig.BUTTON_RIPPLE & 0x55ffffff),rim,null));
    } else if (view instanceof ViewGroup group && !(view instanceof WebView)) {
      if(purple && group instanceof LinearLayout row && row.getOrientation()==LinearLayout.HORIZONTAL
          && row.getChildCount()>0 && row.getContext() instanceof ModuleActivity){
        ViewGroup.LayoutParams lp=row.getLayoutParams();
        int height=Math.round(UiConfig.BUTTON_MIN_HEIGHT_DP*row.getResources().getDisplayMetrics().density);
        if(lp!=null && lp.height>height){
          boolean keysOnly=true;
          for(int i=0;i<row.getChildCount();i++)if(!(row.getChildAt(i) instanceof Button)){keysOnly=false;break;}
          if(keysOnly){lp.height=ViewGroup.LayoutParams.WRAP_CONTENT;row.setLayoutParams(lp);}
        }
      }
      for(int i=0;i<group.getChildCount();i++) apply(group.getChildAt(i),purple,root);
    }
  }
}
