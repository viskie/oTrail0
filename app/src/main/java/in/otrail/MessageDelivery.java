package in.otrail;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import java.io.*;

public class MessageDelivery extends BroadcastReceiver {
  @Override public void onReceive(Context c,Intent i) {
    if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(i.getAction())) return;
    try {
      SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(i);
      if (parts == null || parts.length == 0) return;
      StringBuilder body = new StringBuilder();
      for (SmsMessage p : parts) if (p.getMessageBody()!=null) body.append(p.getMessageBody());
      ContentValues v = new ContentValues();
      v.put("address", parts[0].getOriginatingAddress()); v.put("body",body.toString());
      v.put("date",System.currentTimeMillis()); v.put("date_sent",parts[0].getTimestampMillis());
      v.put("read",0); v.put("seen",0);
      if (i.hasExtra("subscription")) v.put("sub_id",i.getIntExtra("subscription",-1));
      Uri row = c.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI,v);
      if (row == null) throw new IllegalStateException("SMS provider declined incoming message");
      notifyMessage(c,row.hashCode(),"Incoming SMS",new Intent(c,ModuleActivity.class).putExtra("id","mod10"));
    } catch (RuntimeException e) { CrashReports.save(c,"Incoming SMS",e); }
  }
  static void notifyMessage(Context c,int id,String title,Intent open) {
    NotificationManager nm=c.getSystemService(NotificationManager.class);
    nm.createNotificationChannel(new NotificationChannel("messages","Messages",NotificationManager.IMPORTANCE_HIGH));
    PendingIntent tap=PendingIntent.getActivity(c,id,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    nm.notify(id,new Notification.Builder(c,"messages").setSmallIcon(android.R.drawable.ic_dialog_email)
        .setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentTitle(title).setContentIntent(tap).setAutoCancel(true).build());
  }
  public static final class Mms extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i) {
      if (!Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(i.getAction())) return;
      byte[] pdu=i.getByteArrayExtra("data");
      if (pdu==null || pdu.length==0) return;
      final PendingResult result = goAsync();
      new Thread(() -> {
        try { MmsTransfer.receive(c,pdu,i.getIntExtra("subscription",-1)); }
        catch(Exception e) { CrashReports.save(c,"Incoming MMS",e); }
        finally { result.finish(); }
      },"mms-receive").start();
    }
  }
}
