package in.otrail;

import android.content.Context;
import android.os.SystemClock;
import android.telecom.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public final class DialCallPanel extends LinearLayout {
  private static final Set<DialCallPanel> panels = Collections.newSetFromMap(new WeakHashMap<>());
  public DialCallPanel(Context c){super(c);setOrientation(VERTICAL);}
  @Override protected void onAttachedToWindow(){super.onAttachedToWindow();panels.add(this);render();}
  @Override protected void onDetachedFromWindow(){panels.remove(this);super.onDetachedFromWindow();}
  static boolean visible(){for(DialCallPanel p:panels)if(p.isShown() && p.hasWindowFocus())return true;return false;}
  static void refresh(){for(DialCallPanel p:panels)p.render();}
  public boolean tone(char digit){
    TrailCallService service=TrailCallService.instance;
    if(service!=null)for(Call call:service.calls)if(call.getState()==Call.STATE_ACTIVE){
      call.playDtmfTone(digit);
      new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(call::stopDtmfTone,150);
      return true;
    }
    return false;
  }
  private void label(String text){TextView t=new TextView(getContext());t.setTextColor(0xffeeeeee);t.setText(text);addView(t);}
  private LinearLayout row(){LinearLayout row=new LinearLayout(getContext());row.setBaselineAligned(false);addView(row);return row;}
  private void control(LinearLayout row,String text,Runnable action){
    Button b=new Button(getContext());AppStyle.button(b);b.setText(text);b.setOnClickListener(v->action.run());
    row.addView(b,new LinearLayout.LayoutParams(0,-2,1));
  }
  private void render(){
    removeAllViews();TrailCallService s=TrailCallService.instance;
    if(s==null || s.calls.isEmpty()){label("No active call");return;}
    for(Call c:s.calls){
      int state=c.getState();
      label(TrailCallService.number(c)+" · "+(switch(state){case Call.STATE_RINGING -> "Incoming";case Call.STATE_ACTIVE -> "Connected";case Call.STATE_HOLDING -> "On hold";case Call.STATE_DIALING -> "Dialing";case Call.STATE_CONNECTING -> "Connecting";case Call.STATE_DISCONNECTING -> "Ending";default -> "Call";}));
      long connected=c.getDetails().getConnectTimeMillis();
      if(connected>0){
        Chronometer timer=new Chronometer(getContext());timer.setTextColor(0xffeeeeee);
        timer.setBase(SystemClock.elapsedRealtime()-Math.max(0,System.currentTimeMillis()-connected));
        addView(timer);timer.start();
      }
      LinearLayout row=row();
      if(state==Call.STATE_RINGING){
        control(row,"Answer",()->c.answer(VideoProfile.STATE_AUDIO_ONLY));control(row,"Decline",()->c.reject(false,null));
      }else{
        control(row,"End call",c::disconnect);
        if(c.getDetails().can(Call.Details.CAPABILITY_HOLD)){
          boolean held=state==Call.STATE_HOLDING;control(row,held?"Resume":"Hold",()->{if(held)c.unhold();else c.hold();});
        }
      }
    }
    CallAudioState audio=s.getCallAudioState();if(audio==null)return;
    LinearLayout row=row();control(row,audio.isMuted()?"Unmute":"Mute",()->s.setMuted(!audio.isMuted()));
    for(int route:new int[]{1,2,4,8})if((audio.getSupportedRouteMask()&route)!=0){
      if(row.getChildCount()==3)row=row();
      control(row,(audio.getRoute()==route?"✓ ":"")+CallAudioState.audioRouteToString(route),()->s.setAudioRoute(route));
    }
  }
}
