package in.otrail;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.telephony.TelephonyManager;
public final class QuickReplyService extends Service {
  @Override public IBinder onBind(Intent intent) { return null; }
  @Override public int onStartCommand(Intent intent,int flags,int id) {
    try {
      if (intent != null && TelephonyManager.ACTION_RESPOND_VIA_MESSAGE.equals(intent.getAction()) && intent.getData() != null) {
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text != null && text.length() > 0) TelephonyMessaging.send(this,intent.getData().getSchemeSpecificPart(),text.toString());
      }
    } catch (RuntimeException e) { CrashReports.save(this,"Quick reply",e); }
    finally { stopSelf(id); }
    return START_NOT_STICKY;
  }
}
