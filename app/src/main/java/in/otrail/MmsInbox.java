package in.otrail;

import android.app.*;
import android.os.Bundle;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import android.widget.*;

public final class MmsInbox extends Activity {
  @Override protected void onResume(){super.onResume(); list();}
  private void list(){
    ScrollView scroll=new ScrollView(this); LinearLayout rows=new LinearLayout(this); rows.setOrientation(1);
    scroll.addView(rows);setContentView(scroll);
    try(Cursor inbox=getContentResolver().query(Telephony.Mms.Inbox.CONTENT_URI,
        new String[]{"_id","sub","date","ct_l","sub_id","m_type"},null,null,"date DESC")){
      if(inbox!=null)while(inbox.moveToNext()){
        long id=inbox.getLong(0); String title=inbox.getString(1),location=inbox.getString(3);
        int sub=inbox.getInt(4); boolean pending=inbox.getInt(5)==130;
        Button item=new Button(this);AppStyle.button(item);rows.addView(item);
        item.setText((pending?"Download · ":"")+(title==null?"MMS":title)+" · "+android.text.format.DateFormat.format("dd MMM HH:mm",inbox.getLong(2)*1000));
        item.setOnClickListener(v->{try{
          if(pending){MmsTransfer.download(this,ContentUris.withAppendedId(Telephony.Mms.Inbox.CONTENT_URI,id),location,sub);Toast.makeText(this,"Download requested",0).show();}
          else parts(id);
        }catch(Exception e){Toast.makeText(this,e.toString(),1).show();}});
      }
      if(rows.getChildCount()==0){TextView empty=new TextView(this);empty.setText("No multimedia messages");rows.addView(empty);}
    }
  }
  private void parts(long id){
    java.util.ArrayList<String> labels=new java.util.ArrayList<>(),types=new java.util.ArrayList<>();
    java.util.ArrayList<Uri> items=new java.util.ArrayList<>();
    try(Cursor parts=getContentResolver().query(Uri.parse("content://mms/"+id+"/part"),new String[]{"_id","ct","text"},null,null,null)){
      if(parts!=null)while(parts.moveToNext()){
        String type=parts.getString(1); if("application/smil".equals(type))continue;
        types.add(type);labels.add(parts.isNull(2)?type:parts.getString(2));items.add(Uri.parse("content://mms/part/"+parts.getLong(0)));
      }
    }
    new AlertDialog.Builder(this).setTitle("Multimedia message").setItems(labels.toArray(new String[0]),(d,n)->{
      if("text/plain".equals(types.get(n)))new AlertDialog.Builder(this).setMessage(labels.get(n)).setPositiveButton("Close",null).show();
      else try{startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(items.get(n),types.get(n)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}
      catch(RuntimeException e){Toast.makeText(this,"No viewer available",0).show();}
    }).show();
  }
}
