package in.otrail;

import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.TextView;
import in.otrail.modules.KeyboardState;
import in.otrail.modules.KeyboardV1;

/**
 * Host IME. The visible keyboard belongs to the active KB module; Android still requires the
 * user to enable this input method once in system settings before it can become the default.
 */
public final class KeyboardImeService extends InputMethodService implements KeyboardV1.Target {
  private boolean retryModule;
  @Override public View onCreateInputView(){
    try{
      View view = KeyboardHost.create(this,this);
      retryModule = false;
      return view;
    }catch(Exception | LinkageError error){
      retryModule = true;
      TextView message=new TextView(this);
      message.setText("oTraiL KB is not ready\nActivate the KB module in Extension modules, then enable oTraiL KB in Android keyboard settings.");
      message.setTextColor(UiConfig.MODULE_TEXT);
      message.setBackgroundColor(UiConfig.MODULE_BACKGROUND);
      message.setPadding(dp(16),dp(18),dp(16),dp(18));
      message.setTextSize(13);
      return message;
    }
  }

  @Override public boolean onEvaluateFullscreenMode(){
    return false;
  }

  @Override public boolean onEvaluateInputViewShown(){
    if (KeyboardState.hardwareKeyboard(this)) return false;
    return super.onEvaluateInputViewShown();
  }

  @Override public void onStartInputView(EditorInfo info,boolean restarting){
    super.onStartInputView(info,restarting);
    if (KeyboardState.hardwareKeyboard(this)) { hideWindow(); return; }
    if (retryModule) setInputView(onCreateInputView());
    setCandidatesViewShown(false);
  }

  @Override public void text(String text){
    if(text==null||text.isEmpty())return;
    InputConnection connection=getCurrentInputConnection();
    if(connection!=null)connection.commitText(text,1);
  }

  @Override public void key(int keyCode,int metaState){
    InputConnection connection=getCurrentInputConnection();
    if(connection==null)return;
    if(keyCode==KeyEvent.KEYCODE_DEL){
      connection.deleteSurroundingText(1,0);
      return;
    }
    long now=SystemClock.uptimeMillis();
    connection.sendKeyEvent(new KeyEvent(now,now,KeyEvent.ACTION_DOWN,keyCode,0,metaState));
    connection.sendKeyEvent(new KeyEvent(now,now,KeyEvent.ACTION_UP,keyCode,0,metaState));
  }

  private int dp(int value){
    return Math.round(value*getResources().getDisplayMetrics().density);
  }
}
