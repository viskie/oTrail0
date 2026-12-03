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
    return !"mod1".equals(id) && !"mod3".equals(id) && !"mod4".equals(id);
  }
  static void attach(View root) {
    ModuleAppearance style = new ModuleAppearance();
    root.getViewTreeObserver().addOnGlobalLayoutListener(() -> style.apply(root));
  }
  private final WeakHashMap<Button,Boolean> styled = new WeakHashMap<>();
  private void apply(View view) {
    if (view instanceof Button b && !(b instanceof CompoundButton)) {
      if (styled.put(b,true)!=null) return;
      b.setTypeface(Typeface.create(UiConfig.BUTTON_FONT,UiConfig.BUTTON_FONT_STYLE));
      if (b.getForeground()!=null) return;
      float density=b.getResources().getDisplayMetrics().density;
      GradientDrawable rim=new GradientDrawable(); rim.setColor(0);
      rim.setCornerRadius(10*density);
      rim.setStroke(Math.max(1,Math.round(density)),UiConfig.BUTTON_BORDER);
      b.setForeground(new RippleDrawable(ColorStateList.valueOf(UiConfig.BUTTON_RIPPLE & 0x55ffffff),rim,null));
    } else if (view instanceof ViewGroup group && !(view instanceof WebView)) {
      for(int i=0;i<group.getChildCount();i++) apply(group.getChildAt(i));
    }
  }
}
