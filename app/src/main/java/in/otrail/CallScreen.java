package in.otrail;

import android.app.Activity;
import android.os.Bundle;
import android.telecom.*;
import android.widget.*;

public final class CallScreen extends Activity {
  private static CallScreen visible;
  static void refresh() { if (visible != null) visible.render(); }
  @Override public void onCreate(Bundle b) { super.onCreate(b); }
  @Override protected void onStart() { super.onStart();
    if (!getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) {
      ModuleStore store=new ModuleStore(this);
      String active=store.active("mod9");
      try {
        for(SignedModuleCatalog.Release release:store.catalog(false)){
          if("mod9".equals(release.id()) && active.equals(release.version()) && release.minApp()>=82 && store.installed(release)){
            startActivity(new android.content.Intent(this,ModuleActivity.class).putExtra("id","mod9"));
            finish();return;
          }
        }
      }catch(Exception error){android.util.Log.w("oTraiL-Phone","Using Telecom call controls",error);}
    }
    visible = this; render(); }
  @Override protected void onStop() { if (visible == this) visible = null; super.onStop(); }

  private void button(LinearLayout row, String label, Runnable action) {
    Button button = new Button(this); AppStyle.button(button); button.setText(label);
    button.setOnClickListener(v -> action.run()); row.addView(button);
  }

  private void render() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
    scroll.addView(body); setContentView(scroll);
    TrailCallService service = TrailCallService.instance;
    if (service == null || service.calls.isEmpty()) {
      Toast.makeText(this, "No active call", Toast.LENGTH_SHORT).show(); finish(); return;
    }
    for (Call c : service.calls) {
      TextView title = new TextView(this);
      title.setText(TrailCallService.number(c) + " · " + (switch(c.getState()) { case Call.STATE_RINGING -> "Incoming"; case Call.STATE_ACTIVE -> "Connected"; case Call.STATE_HOLDING -> "On hold"; case Call.STATE_DIALING -> "Dialing"; default -> "Call"; }));
      body.addView(title);
      if (c.getState() == Call.STATE_RINGING) {
        button(body,"Answer", () -> c.answer(VideoProfile.STATE_AUDIO_ONLY));
        button(body,"Decline", () -> c.reject(false, null));
      } else {
        button(body,"End call", c::disconnect);
        if (c.getDetails().can(Call.Details.CAPABILITY_HOLD)) {
          boolean held = c.getState() == Call.STATE_HOLDING;
          button(body,held ? "Resume" : "Hold", () -> { if (held) c.unhold(); else c.hold(); });
        }
        if (c.getState() == Call.STATE_ACTIVE) {
          LinearLayout row = null;
          for (char digit : "123456789*0#".toCharArray()) {
            if (row == null || row.getChildCount() == 3) { row = new LinearLayout(this); body.addView(row); }
            button(row, String.valueOf(digit), () -> { c.playDtmfTone(digit); body.postDelayed(c::stopDtmfTone, 150); });
          }
        }
      }
    }
    CallAudioState audio = service.getCallAudioState();
    if (audio == null) return;
    button(body, audio.isMuted() ? "Unmute" : "Mute", () -> service.setMuted(!audio.isMuted()));
    for (int route : new int[]{CallAudioState.ROUTE_EARPIECE, CallAudioState.ROUTE_SPEAKER,
        CallAudioState.ROUTE_WIRED_HEADSET, CallAudioState.ROUTE_BLUETOOTH})
      if ((audio.getSupportedRouteMask() & route) != 0)
        button(body, CallAudioState.audioRouteToString(route), () -> service.setAudioRoute(route));
  }
}
