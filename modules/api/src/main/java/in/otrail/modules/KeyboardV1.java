package in.otrail.modules;

import android.content.Context;
import android.view.View;

/** Optional keyboard capability implemented by a downloadable module alongside ModuleV1. */
public interface KeyboardV1 {
  int API_VERSION=1;
  interface Target {
    /** Insert ordinary text at the current cursor. */
    void text(String text);
    /** Send a control key; metaState uses android.view.KeyEvent.META_* flags. */
    void key(int keyCode,int metaState);
  }
  View createKeyboard(Context context,Target target);
  default void close(){}
}
