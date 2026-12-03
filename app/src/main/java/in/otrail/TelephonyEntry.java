package in.otrail;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.TelecomManager;
import android.widget.*;

/** A system handler must work even if its downloadable UI has been deactivated. */
public final class TelephonyEntry extends Activity {
  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    boolean sms = Intent.ACTION_SENDTO.equals(getIntent().getAction());
    LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
    EditText number = new EditText(this); number.setSingleLine(); number.setHint("Phone number");
    number.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
    if (getIntent().getData() != null) number.setText(getIntent().getData().getSchemeSpecificPart().split("\\?",2)[0]);
    body.addView(number);
    EditText message = new EditText(this);
    if (sms) { message.setHint("Message"); message.setText(getIntent().getStringExtra("sms_body")); body.addView(message); }
    Button submit = new Button(this); AppStyle.button(submit); submit.setText(sms ? "Send SMS" : "Call"); body.addView(submit);
    submit.setOnClickListener(v -> {
      String to = number.getText().toString().trim();
      if (to.isEmpty()) { number.setError("Enter a number"); return; }
      try {
        if (sms) {
          String text = message.getText().toString();
          if (text.isEmpty()) { message.setError("Enter a message"); return; }
          TelephonyMessaging.send(this,to,text);
        } else getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel",to,null),new Bundle());
        finish();
      } catch (RuntimeException e) { Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show(); }
    });
    setContentView(body);
  }
}
