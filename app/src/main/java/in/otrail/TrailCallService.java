package in.otrail;

import android.app.*;
import android.content.*;
import android.telecom.*;
import java.util.ArrayList;

/** Telecom owns the calls. The activity and notifications observe the same live list. */
public final class TrailCallService extends InCallService {
  static TrailCallService instance;
  final ArrayList<Call> calls = new ArrayList<>();
  private final Call.Callback callback = new Call.Callback() {
    @Override public void onStateChanged(Call call, int state) { update(); }
    @Override public void onDetailsChanged(Call call, Call.Details details) { update(); }
  };

  @Override public void onCallAdded(Call call) {
    super.onCallAdded(call);
    instance = this;
    calls.add(call);
    call.registerCallback(callback);
    update();
    if (call.getState() != Call.STATE_RINGING && !DialCallPanel.visible())
      startActivity(new Intent(this, CallScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
  }

  @Override public void onCallRemoved(Call call) {
    call.unregisterCallback(callback);
    calls.remove(call);
    update();
    super.onCallRemoved(call);
  }

  @Override public void onCallAudioStateChanged(CallAudioState state) { CallScreen.refresh(); DialCallPanel.refresh(); }

  static String number(Call call) {
    android.net.Uri handle = call.getDetails().getHandle();
    return handle == null ? "Unknown caller" : handle.getSchemeSpecificPart();
  }

  private void update() {
    DialCallPanel.refresh();
    CallScreen.refresh();
    NotificationManager manager = getSystemService(NotificationManager.class);
    if (calls.isEmpty()) { manager.cancel(7160); return; }
    Call call = calls.get(0);
    for (Call candidate : calls) if (candidate.getState() == Call.STATE_RINGING) call = candidate;
    boolean ringing = call.getState() == Call.STATE_RINGING;
    String channel = ringing ? "incoming-calls" : "ongoing-calls";
    manager.createNotificationChannel(new NotificationChannel(channel, ringing ? "Incoming calls" : "Ongoing calls",
        ringing ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_LOW));
    PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, CallScreen.class),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification.Builder builder = new Notification.Builder(this, channel)
        .setSmallIcon(android.R.drawable.sym_action_call).setCategory(Notification.CATEGORY_CALL)
        .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).setOnlyAlertOnce(true)
        .setContentTitle(ringing ? "Incoming call" : "Call in progress")
        .setContentText(number(call)).setContentIntent(open);
    if (ringing) builder.setFullScreenIntent(open, true);
    manager.notify(7160, builder.build());
  }

  @Override public void onDestroy() {
    for (Call c : calls) c.unregisterCallback(callback);
    calls.clear();
    instance = null;
    update();
    super.onDestroy();
  }
}
