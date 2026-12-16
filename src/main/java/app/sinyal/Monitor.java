package app.sinyal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

public final class Monitor extends Service {
  static final String ONCE = "scan", AUTO = "auto", UNLOCK = "unlock";
  // UI state lives on the main thread. The worker only reads the stop request.
  private enum Stop { NONE, EXIT, UNLOCK }
  static String message = "";
  static Runnable listener;
  private static String action = "";
  private static volatile Stop stop = Stop.NONE;
  static boolean busy() {
    return !action.isEmpty();
  }
  static boolean autoActive() {
    return AUTO.equals(action);
  }
  static boolean canUnlock() {
    return !busy() || autoActive() && stop == Stop.NONE;
  }
  static void stopAuto() {
    if (autoActive()) {
      stop = Stop.UNLOCK;
      show("Unlocking…");
    }
  }
  static void show(String text) {
    message = text;
    if (listener != null)
      listener.run();
  }

  private final Handler main = new Handler(Looper.getMainLooper());
  private LockStore saved;
  private TelephonyManager phone;
  private long probeAt;
  private String lastProgress = "";
  private void progress(String text) {
    if (lastProgress.equals(text))
      return;
    lastProgress = text;
    main.post(() -> {
      if (stop == Stop.NONE)
        show(text);
    });
  }
  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  private void foreground() {
    NotificationManager manager = getSystemService(NotificationManager.class);
    manager.createNotificationChannel(
        new NotificationChannel("auto", "Auto Mode", NotificationManager.IMPORTANCE_LOW));
    PendingIntent open = PendingIntent.getActivity(
        this, 1, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE);
    PendingIntent end = PendingIntent.getService(
        this, 2, new Intent(this, Monitor.class).setAction(UNLOCK), PendingIntent.FLAG_IMMUTABLE);
    startForeground(19,
        new Notification.Builder(this, "auto")
            .setSmallIcon(R.drawable.ic_signal_lock)
            .setContentTitle(getApplicationInfo().loadLabel(getPackageManager()))
            .setContentText("Auto Mode is on")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "Unlock", end).build())
            .build());
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    String requested = intent == null ? null : intent.getAction();
    if (busy()) {
      if (UNLOCK.equals(requested))
        stopAuto();
      return START_NOT_STICKY;
    }
    if (!AUTO.equals(requested) && !ONCE.equals(requested) && !UNLOCK.equals(requested)) {
      stopSelf();
      return START_NOT_STICKY;
    }
    boolean automatic = AUTO.equals(requested);
    if (automatic)
      foreground();
    stop = Stop.NONE;
    action = requested;
    lastProgress = "";
    show(UNLOCK.equals(requested) ? "Unlocking…" : "Scanning…");
    new Thread(() -> {
      String result;
      try {
        saved = new LockStore(this);
        if (!saved.sameSlot())
          throw new IOException("SIM");
        phone = getSystemService(TelephonyManager.class).createForSubscriptionId(saved.sub);
        result = runSession(requested);
      } catch (Exception e) {
        result = explain(e.getMessage());
        if (saved != null && saved.hasCell()) {
          if (automatic && releaseAfterFailure())
            result += " Cell released.";
          else
            result += " Check the lock.";
        }
      }
      final String finalMessage = result;
      main.post(() -> {
        saved = null;
        phone = null;
        action = "";
        stop = Stop.NONE;
        if (automatic)
          stopForeground(STOP_FOREGROUND_REMOVE);
        show(finalMessage);
        stopSelf();
      });
    }, "lte-lock").start();
    return START_NOT_STICKY;
  }
  @Override
  public void onTaskRemoved(Intent i) {
    if (autoActive() && stop == Stop.NONE)
      stop = Stop.EXIT;
  }
  @Override
  public void onDestroy() {
    if (busy() && stop == Stop.NONE)
      stop = Stop.EXIT;
    super.onDestroy();
  }

  private static String explain(String reason) {
    if (reason == null)
      return "Could not access the modem.";
    switch (reason) {
      case "BAND_INFO":
        return "The modem could not report its LTE bands.";
      case "BAND_OTHER":
        return "A different band selection is active. No bands changed.";
      case "BAND_CELL":
        return "Another cell lock is active.";
      case "BAND_VERIFY":
        return "Could not verify the LTE bands. Try Unlock again.";
      case "CALL":
        return "Try again after the call.";
      case "SIM":
        return "Check the active data SIM.";
      case "STALE":
        return "The selected cell disappeared. Scan again.";
      case "CHANGED":
      case "CUSTOM_LIST":
      case "CUSTOM_LOCK":
        return "Another lock is active. It was left unchanged.";
      case "UNSUPPORTED_LIST":
      case "LENGTH":
      case "FORMAT":
      case "RESULT":
        return "The modem returned an unsupported response.";
      case "ROOT":
        return "Allow root access and try again.";
      case "SAFE":
        return "Check mobile data and the active network.";
      case "STORAGE":
        return "Could not save the lock state.";
      case "TIMEOUT":
        return "The modem did not respond.";
      case "VERIFY":
        return "The modem did not confirm the change.";
      case "QRTR":
      case "CONNECT":
      case "LOOKUP":
      case "NAS":
      case "ABI":
      case "ADDRESS":
        return "This phone does not provide the required Qualcomm modem access.";
      default:
        return "The modem could not complete the request.";
    }
  }
  private Modem modem() throws IOException {
    return new Modem(getApplicationInfo().nativeLibraryDir, saved.slot);
  }
  private boolean idle() {
    TelecomManager telecom = getSystemService(TelecomManager.class);
    return telecom != null && !telecom.isInCall()
        && phone.getCallStateForSubscription() == TelephonyManager.CALL_STATE_IDLE;
  }
  private void guard() throws IOException {
    if (!saved.sameSlot())
      throw new IOException("SIM");
    if (!idle())
      throw new IOException("CALL");
  }
  private boolean select(Modem m, String current, String target, String network)
      throws IOException {
    guard();
    if (!saved.active() || !network.equals(phone.getNetworkOperator()) || !phone.isDataEnabled())
      throw new IOException("SAFE");
    saved.prepare(current, target);
    try {
      m.move(current, target);
    } catch (IOException e) {
      if (!"STALE".equals(e.getMessage()))
        throw e;
      // The helper reports STALE only before writing anything to the modem.
      saved.applied(current);
      return false;
    }
    saved.applied(target);
    return true;
  }
  private void releaseCell(Modem m) throws IOException {
    String actual = m.lock();
    saved.check(actual);
    if (!actual.isEmpty()) {
      guard();
      m.move(actual, "");
      if (!m.lock().isEmpty())
        throw new IOException("VERIFY");
    }
    if (saved.hasCell())
      saved.applied("");
  }
  private boolean releaseAfterFailure() {
    try (Modem m = modem()) {
      releaseCell(m);
      return true;
    } catch (Exception ignored) {
      return false;
    }
  }
  // Only the explicit Unlock action migrates the old, separate single-band setting.
  private String unlock(Modem m) throws IOException {
    releaseCell(m);
    int band = saved.oldBand();
    if (band > 0) {
      if (saved.oldSlot() != saved.slot)
        return "Switch to SIM " + saved.oldSlot() + " to unlock its band.";
      guard();
      if (!saved.active())
        throw new IOException("SIM");
      progress("Restoring LTE bands…");
      m.restore(band);
      if (!saved.active())
        throw new IOException("BAND_VERIFY");
      saved.clearBand(band);
    }
    return "Unlocked";
  }

  private static long now() {
    return SystemClock.elapsedRealtime();
  }
  private void probe(LinkWatch watch) {
    if (now() < probeAt)
      return;
    probeAt = now() + 1000;
    ConnectivityManager cm = getSystemService(ConnectivityManager.class);
    Network mobile = cm.getActiveNetwork();
    NetworkCapabilities caps = mobile == null ? null : cm.getNetworkCapabilities(mobile);
    if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)) {
      watch.skipProbe();
      return;
    }
    long start = now();
    try (Socket socket = new Socket()) {
      mobile.bindSocket(socket);
      socket.connect(
          new InetSocketAddress(InetAddress.getByAddress(new byte[] {1, 1, 1, 1}), 443), 520);
      watch.latency(now() - start);
    } catch (IOException timeout) {
      watch.latency(-1);
    }
  }

  private String runSession(String requested) throws IOException {
    try (Modem m = modem()) {
      if (UNLOCK.equals(requested))
        return unlock(m);
      boolean automatic = AUTO.equals(requested);
      Rank history = new Rank();
      LinkWatch watch = new LinkWatch();
      String network = phone.getNetworkOperator();
      probeAt = 0;
      long start = now(), lastChange = 0;
      boolean first = true;
      while (stop == Stop.NONE) {
        long at = now();
        if (!saved.active())
          throw new IOException("SIM");
        if (!idle()) {
          if (!automatic)
            throw new IOException("CALL");
          history.reset();
          watch.clear();
          progress("Paused during call");
          SystemClock.sleep(750);
          continue;
        }
        if (watch.resting(at)) {
          SystemClock.sleep(450);
          continue;
        }
        Rank.Frame f = m.read();
        saved.check(f.lock);
        boolean unlocked = f.lock.isEmpty();
        if (unlocked && saved.hasCell())
          saved.applied("");
        if (!first) {
          boolean online = !unlocked
              && watch.connected(f.lock.equals(f.serving),
                  phone.getDataState() == TelephonyManager.DATA_CONNECTED, at);
          if (online) {
            if (!automatic)
              return "Locked   " + Rank.name(f.serving);
            progress("Auto   " + Rank.name(f.serving));
            probe(watch);
          } else if (!unlocked && !watch.lost(at)) {
            progress("Connecting…");
            history.reset();
            SystemClock.sleep(420);
            continue;
          }
          if (!online || watch.releaseForLatency(now() - lastChange)) {
            if (!unlocked)
              releaseCell(m);
            if (!automatic)
              return unlocked ? "The modem released the lock." : "No connection. Lock released.";
            progress("Reconnecting without a lock…");
            first = true;
            history.reset();
            watch.backoff(now());
            continue;
          }
        }
        if (network == null || network.isEmpty())
          network = phone.getNetworkOperator();
        history.sort(f, at);
        String choice = history.choose(f, first, watch.slow(), now() - lastChange);
        if (stop != Stop.NONE)
          break;
        if (!choice.isEmpty() && network != null && !network.isEmpty()) {
          if (choice.equals(f.lock) || select(m, f.lock, choice, network)) {
            first = false;
            lastChange = now();
            watch.clear();
            progress("Connecting…");
          } else {
            if (!automatic)
              throw new IOException("STALE");
            history.reset();
            progress("Scanning…");
          }
        } else if (first && now() - start >= 1900) {
          if (!automatic)
            return "No suitable LTE cell found.";
          progress("Waiting for LTE…");
        }
        long delay = (first ? 420 : 550) - (now() - at);
        if (delay > 0 && stop == Stop.NONE)
          SystemClock.sleep(delay);
      }
      if (stop == Stop.UNLOCK)
        return unlock(m);
      releaseCell(m);
      return saved.oldBand() > 0 ? "Cell released. Band restriction remains." : "Unlocked";
    }
  }
}
