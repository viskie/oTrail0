package in.otrail;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import androidx.core.content.FileProvider;
import com.google.android.mms.pdu_alt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class MmsTransfer extends BroadcastReceiver {
  static synchronized void receive(Context c,byte[] bytes,int subscription) throws Exception {
    GenericPdu pdu = new PduParser(bytes,true).parse();
    if (!(pdu instanceof NotificationInd notification)) return;
    String location = new String(notification.getContentLocation(),StandardCharsets.ISO_8859_1);
    Uri remote = Uri.parse(location);
    if (!("http".equalsIgnoreCase(remote.getScheme()) || "https".equalsIgnoreCase(remote.getScheme()))) return;
    try (Cursor previous=c.getContentResolver().query(Telephony.Mms.Inbox.CONTENT_URI,new String[]{"_id"},"ct_l=?",new String[]{location},null)) {
      if (previous != null && previous.moveToFirst()) return;
    }
    PduPersister store=PduPersister.getPduPersister(c);
    Uri row=store.persist(notification,Telephony.Mms.Inbox.CONTENT_URI,true,false,null,subscription);
    MessageDelivery.notifyMessage(c,row.hashCode(),"Incoming multimedia message",new Intent(c,MmsInbox.class));
    download(c,row,location,subscription);
  }

  static void download(Context c,Uri row,String location,int subscription) throws Exception {
    File folder=new File(c.getCacheDir(),"carrier-mms");
    if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create MMS transfer folder");
    File file=File.createTempFile("download-", ".pdu",folder);
    Uri content=FileProvider.getUriForFile(c,c.getPackageName()+".mms-transfer",file);
    Intent finished=new Intent(c,MmsTransfer.class).setData(content).putExtra("row",row.toString()).putExtra("sub",subscription);
    PendingIntent callback=PendingIntent.getBroadcast(c,0,finished,PendingIntent.FLAG_IMMUTABLE);
    SmsManager sms=subscription<0 ? SmsManager.getDefault() : SmsManager.getSmsManagerForSubscriptionId(subscription);
    try { sms.downloadMultimediaMessage(c,location,content,null,callback); }
    catch (RuntimeException e) { file.delete(); throw e; }
  }

  @Override public void onReceive(Context c,Intent intent) {
    int code=getResultCode();
    PendingResult result=goAsync();
    new Thread(() -> {
      Uri content=intent.getData();
      try {
        if (code != Activity.RESULT_OK) throw new IOException("Carrier download result "+code);
        byte[] bytes;
        try(InputStream in=c.getContentResolver().openInputStream(content);ByteArrayOutputStream out=new ByteArrayOutputStream()) {
          byte[] buffer=new byte[8192]; int n;
          while((n=in.read(buffer))!=-1) {
            if(out.size()+n>32*1024*1024)throw new IOException("MMS exceeds transfer limit");
            out.write(buffer,0,n);
          }
          bytes=out.toByteArray();
        }
        GenericPdu message=new PduParser(bytes,true).parse();
        if (!(message instanceof RetrieveConf)) throw new IOException("Carrier returned an invalid MMS");
        Uri saved=PduPersister.getPduPersister(c).persist(message,Telephony.Mms.Inbox.CONTENT_URI,true,false,null,intent.getIntExtra("sub",-1));
        c.getContentResolver().delete(Uri.parse(intent.getStringExtra("row")),null,null);
        MessageDelivery.notifyMessage(c,saved.hashCode(),"Multimedia message received",new Intent(c,MmsInbox.class));
      } catch(Exception e) {
        CrashReports.save(c,"MMS download",e);
        MessageDelivery.notifyMessage(c,7140,"MMS download failed · tap to retry",new Intent(c,MmsInbox.class));
      } finally {
        try { c.getContentResolver().delete(content,null,null); } finally { result.finish(); }
      }
    },"mms-persist").start();
  }
}
