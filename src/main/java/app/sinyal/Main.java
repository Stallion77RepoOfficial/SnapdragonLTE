package app.sinyal;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class Main extends Activity {
  private static final int BG = 0xff111214, SURFACE = 0xff28292d, TEXT = 0xffededee,
                           SECONDARY = 0xffc0c4c9;
  private TextView status;
  private Button scan, auto, unlock;
  private String pending;
  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }
  private Button button(LinearLayout parent, String title, boolean primary, String action) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setText(title);
    b.setTextSize(18);
    b.setMinHeight(dp(56));
    b.setPadding(dp(12), dp(10), dp(12), dp(10));
    b.setTextColor(primary ? BG : TEXT);
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(primary ? SECONDARY : SURFACE);
    shape.setCornerRadius(dp(14));
    b.setStateListAnimator(null);
    b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x20808080), shape, null));
    b.setOnClickListener(v -> request(action));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = dp(10);
    parent.addView(b, p);
    return b;
  }
  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    if (state != null)
      pending = state.getString("pending");
    getWindow().setStatusBarColor(BG);
    getWindow().setNavigationBarColor(BG);
    ScrollView scroll = new ScrollView(this);
    scroll.setBackgroundColor(BG);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setGravity(Gravity.CENTER);
    int side = Math.max(
        dp(24), (getWindowManager().getCurrentWindowMetrics().getBounds().width() - dp(420)) / 2);
    body.setPadding(side, dp(24), side, dp(24));
    TextView title = new TextView(this);
    title.setText(getTitle());
    title.setTextSize(27);
    title.setTextColor(TEXT);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    title.setGravity(Gravity.CENTER);
    body.addView(title);
    status = new TextView(this);
    status.setGravity(Gravity.CENTER);
    status.setTextSize(18);
    status.setTextColor(SECONDARY);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    status.setPadding(0, dp(12), 0, 0);
    body.addView(status);
    LinearLayout actions = new LinearLayout(this);
    actions.setOrientation(LinearLayout.VERTICAL);
    actions.setPadding(0, dp(22), 0, 0);
    body.addView(actions, new LinearLayout.LayoutParams(-1, -2));
    scan = button(actions, "Scan & Lock", true, Monitor.ONCE);
    auto = button(actions, "Auto Mode", false, Monitor.AUTO);
    unlock = button(actions, "Unlock", false, Monitor.UNLOCK);
    scroll.addView(body);
    setContentView(scroll);
  }
  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putString("pending", pending);
    super.onSaveInstanceState(state);
  }
  @Override
  protected void onResume() {
    super.onResume();
    Monitor.listener = this::render;
    render();
  }
  @Override
  protected void onPause() {
    Monitor.listener = null;
    super.onPause();
  }
  private void render() {
    boolean active = Monitor.autoActive();
    LockStore saved = new LockStore(this);
    boolean cell = saved.hasCell(), band = saved.oldBand() > 0;
    String label = Monitor.message;
    if (label.isEmpty()) {
      if (cell)
        label = "Saved cell lock";
      else if (band)
        label = "Saved band restriction on SIM " + saved.oldSlot();
    }
    status.setText(label);
    status.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
    scan.setVisibility(active ? View.GONE : View.VISIBLE);
    auto.setVisibility(active ? View.GONE : View.VISIBLE);
    unlock.setVisibility(active || cell || band ? View.VISIBLE : View.GONE);
    scan.setEnabled(!Monitor.busy());
    auto.setEnabled(!Monitor.busy());
    unlock.setEnabled(Monitor.canUnlock());
  }
  private void request(String action) {
    if (Monitor.autoActive() && Monitor.UNLOCK.equals(action)) {
      Monitor.stopAuto();
      return;
    }
    if (Monitor.busy() || pending != null)
      return;
    if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
        != PackageManager.PERMISSION_GRANTED) {
      pending = action;
      requestPermissions(new String[] {Manifest.permission.READ_PHONE_STATE}, 1);
      return;
    }
    Intent intent = new Intent(this, Monitor.class).setAction(action);
    try {
      if (action.equals(Monitor.AUTO))
        startForegroundService(intent);
      else
        startService(intent);
    } catch (IllegalStateException | SecurityException denied) {
      Monitor.show("Open the app to try again.");
    }
  }
  @Override
  public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(code, permissions, results);
    if (code != 1)
      return;
    String action = pending;
    pending = null;
    if (action != null && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
      request(action);
    else
      Monitor.show("Allow phone access to check calls.");
  }
}
