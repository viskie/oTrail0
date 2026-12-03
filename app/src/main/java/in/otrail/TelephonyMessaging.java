package in.otrail;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import java.util.ArrayList;

/** Only the default SMS application is responsible for writing its outgoing messages. */
public final class TelephonyMessaging {
  public static void send(Context c,String to,String text) {
    SmsManager sms = SmsManager.getDefault();
    ArrayList<String> parts = sms.divideMessage(text);
    ArrayList<PendingIntent> sent = null;
    Uri row = null;
    if (c.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(c))) {
      ContentValues values = new ContentValues();
      values.put("address",to); values.put("body",text); values.put("date",System.currentTimeMillis());
      values.put("read",1); values.put("seen",1);
      row = c.getContentResolver().insert(Telephony.Sms.Outbox.CONTENT_URI,values);
      if (row == null) throw new IllegalStateException("Cannot save outgoing SMS");
      sent = new ArrayList<>();
      for (int i=0;i<parts.size();i++) {
        Intent result = new Intent(c,Sent.class).setData(row.buildUpon().appendQueryParameter("part",String.valueOf(i)).build())
            .putExtra("count",parts.size());
        sent.add(PendingIntent.getBroadcast(c,0,result,PendingIntent.FLAG_IMMUTABLE));
      }
    }
    try { sms.sendMultipartTextMessage(to,null,parts,sent,null); }
    catch (RuntimeException e) { if (row != null) mark(c,row,Telephony.Sms.MESSAGE_TYPE_FAILED); throw e; }
  }
  private static void mark(Context c,Uri row,int type) {
    ContentValues v = new ContentValues(); v.put("type",type);
    c.getContentResolver().update(row,v,"type=?",new String[]{String.valueOf(Telephony.Sms.MESSAGE_TYPE_OUTBOX)});
  }
  public static final class Sent extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent intent) {
      Uri data = intent.getData();
      if (data == null) return;
      Uri row = data.buildUpon().clearQuery().build();
      SharedPreferences state = c.getSharedPreferences("sms-parts",0);
      String key = row.toString();
      java.util.HashSet<String> completed = new java.util.HashSet<>(state.getStringSet(key,java.util.Collections.emptySet()));
      completed.add(data.getQueryParameter("part"));
      boolean failed = state.getBoolean(key+".failed",false) || getResultCode() != Activity.RESULT_OK;
      if (completed.size() >= intent.getIntExtra("count",1)) {
        mark(c,row,failed ? Telephony.Sms.MESSAGE_TYPE_FAILED : Telephony.Sms.MESSAGE_TYPE_SENT);
        state.edit().remove(key).remove(key+".failed").commit();
      } else state.edit().putStringSet(key,completed).putBoolean(key+".failed",failed).commit();
    }
  }
}
