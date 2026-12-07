package in.otrail;

import android.content.res.Resources;
import android.graphics.drawable.DrawableWrapper;
import android.util.AttributeSet;
import org.xmlpull.v1.XmlPullParser;

/** Allows native module dialog themes to inflate the navigation search panel. */
public final class NavigationPopupBackground extends DrawableWrapper {
  public NavigationPopupBackground(){super(null);}
  @Override public void inflate(Resources resources, XmlPullParser parser,
      AttributeSet attributes, Resources.Theme theme){
    setDrawable(AppDialogs.panel(resources, AppDialogs.defaultStyle()));
  }
}
