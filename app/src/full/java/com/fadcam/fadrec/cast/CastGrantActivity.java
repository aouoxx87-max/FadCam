package com.fadcam.fadrec.cast;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;

/**
 * Non-exported single request Activity. A restored Activity has only its ID,
 * never grant data.
 */
public final class CastGrantActivity extends Activity {
  private String id;
  private boolean prompted, returned;
  private static final int SYSTEM_SCOPE = 801;
  @Override
  protected void onActivityResult(int request, int code, Intent data) {
    super.onActivityResult(request, code, data);
    if (request != SYSTEM_SCOPE || returned)
      return;
    returned = true;
    try {
      CastConsent.result(this, id, code, data);
    } finally {
      finish();
    }
  }
  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    id = getIntent().getStringExtra(CastConsent.REQUEST);
    prompted = state != null && state.getBoolean("asked");
    if (!CastConsent.isPending(id)) {
      finish();
      return;
    }
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    int pad = (int)(20 * getResources().getDisplayMetrics().density);
    col.setPadding(pad, pad, pad, pad);
    var label = new TextView(this);
    label.setText("Share silently with " + CastConsent.alias(id) +
                  (". Android controls which app or screen is shared. Cancel " +
                   "at any time."));
    col.addView(label);
    var choose = new Button(this);
    choose.setText("Choose in Android…");
    choose.setEnabled(!prompted);
    col.addView(choose);
    choose.setOnClickListener(v -> {
      try {
        Intent request = CastConsent.systemPrompt(this, id);
        if (request == null) {
          finish();
          return;
        }
        prompted = true;
        choose.setEnabled(false);
        startActivityForResult(request, SYSTEM_SCOPE);
      } catch (RuntimeException denied) {
        finish();
      }
    });
    if (android.os.Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
      var notice = new Button(this);
      notice.setText(
          "Optional: allow the sharing notification (stop is also in the app)");
      notice.setOnClickListener(
          v
          -> requestPermissions(
              new String[] {android.Manifest.permission.POST_NOTIFICATIONS},
              802));
      col.addView(notice);
    }
    var cancel = new Button(this);
    cancel.setText(android.R.string.cancel);
    col.addView(cancel);
    cancel.setOnClickListener(v -> finish());
    setContentView(col);
  }
  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putBoolean("asked", prompted);
  }
  @Override
  protected void onStop() {
    super.onStop();
    if (CastConsent.locked(this) ||
        (!prompted && !isChangingConfigurations())) {
      CastConsent.cancel(id);
      finish();
    }
  }
  @Override
  protected void onDestroy() {
    if (!returned && !isChangingConfigurations())
      CastConsent.cancel(id);
    super.onDestroy();
  }
}
