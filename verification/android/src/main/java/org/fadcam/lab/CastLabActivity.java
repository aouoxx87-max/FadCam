package org.fadcam.lab;
import android.content.*;
import android.os.Bundle;
import android.widget.*;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;
import com.fadcam.fadrec.cast.CastProjectionService;
import com.fadcam.fadrec.cast.CastSheet;

/**
 * Isolated launcher: no onboarding, recorder, advertising, cloud client or
 * boot receiver.
 */
public final class CastLabActivity extends FragmentActivity {
  private Button stop;
  private final BroadcastReceiver stateChanged = new BroadcastReceiver() {
    public void onReceive(Context c, Intent i) { refresh(); }
  };
  private void refresh() {
    String id = CastProjectionService.currentId();
    stop.setTag(id);
    stop.setVisibility(id == null ? android.view.View.GONE
                                  : android.view.View.VISIBLE);
  }
  @Override
  protected void onStart() {
    super.onStart();
    ContextCompat.registerReceiver(
        this, stateChanged, new IntentFilter(CastProjectionService.STATE),
        ContextCompat.RECEIVER_NOT_EXPORTED);
    refresh();
  }
  @Override
  protected void onStop() {
    unregisterReceiver(stateChanged);
    super.onStop();
  }
  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    int p = (int)(24 * getResources().getDisplayMetrics().density);
    col.setPadding(p, p, p, p);
    TextView title = new TextView(this);
    title.setText("FadCast verification · silent local link");
    title.setTextSize(22);
    col.addView(title);
    TextView hint = new TextView(this);
    hint.setText("Enable discovery on your lab Mac, then choose it and " +
                 "compare both screens. Nothing starts automatically.");
    col.addView(hint);
    Button open = new Button(this);
    open.setText("Choose receiver");
    col.addView(open);
    open.setOnClickListener(v -> {
      var fm = getSupportFragmentManager();
      if (!fm.isStateSaved() && fm.findFragmentByTag("nearby") == null)
        new CastSheet().showNow(fm, "nearby");
    });
    stop = new Button(this);
    stop.setText("Stop screen sharing");
    stop.setOnClickListener(
        v -> CastProjectionService.stopFromPhone((String)v.getTag()));
    col.addView(stop);
    setContentView(col);
  }
}
