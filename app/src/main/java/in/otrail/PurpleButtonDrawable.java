package in.otrail;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Rounded button face and a neon halo measured in physical display pixels. */
public final class PurpleButtonDrawable extends Drawable {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF rim = new RectF();
  private int alpha = 255;
  @Override public boolean isStateful() { return true; }
  @Override protected boolean onStateChange(int[] state) { invalidateSelf(); return true; }
  @Override public void draw(Canvas canvas) {
    boolean active=false, enabled=false;
    for(int state:getState()){
      if(state==android.R.attr.state_enabled) enabled=true;
      if(state==android.R.attr.state_selected || state==android.R.attr.state_activated
          || state==android.R.attr.state_pressed || state==android.R.attr.state_focused) active=true;
    }
    float halo=UiConfig.BUTTON_GLOW_PX;
    rim.set(getBounds()); rim.inset(halo+0.5f,halo+0.5f);
    if(rim.isEmpty())return;
    float density=canvas.getDensity()>0 ? canvas.getDensity()/160f : 1f;
    float radius=Math.min(rim.height()/2f,UiConfig.BUTTON_RADIUS_DP*density);
    paint.setStyle(Paint.Style.STROKE);
    for(int layer=2;layer>=1;layer--){
      paint.setColor(UiConfig.BUTTON_BORDER);
      paint.setAlpha(Math.round(alpha*(enabled?1:0.4f)*(layer==2?0.20f:0.40f)));
      paint.setStrokeWidth(1f+halo*layer);
      canvas.drawRoundRect(rim,radius,radius,paint);
    }
    paint.setStyle(Paint.Style.FILL);paint.setColor(active&&enabled?UiConfig.BUTTON_ACTIVE_FILL:UiConfig.BUTTON_FACE);
    paint.setAlpha(alpha);canvas.drawRoundRect(rim,radius,radius,paint);
    paint.setStyle(Paint.Style.STROKE);paint.setColor(UiConfig.BUTTON_BORDER);paint.setAlpha(enabled?alpha:alpha/2);
    paint.setStrokeWidth(1f);canvas.drawRoundRect(rim,radius,radius,paint);
  }
  @Override public void setAlpha(int value){alpha=value;invalidateSelf();}
  @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
  @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
