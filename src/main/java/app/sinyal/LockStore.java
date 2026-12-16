package app.sinyal;
import android.content.Context;
import android.content.SharedPreferences;
import android.telephony.SubscriptionManager;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keep the keys used by Sinyal so an in-place upgrade can release its locks. */
final class LockStore {
  // v0.5 saved a localized sentence, with the SIM at the start and LTE band at the end.
  private static final Pattern OLD_BAND =
      Pattern.compile("SIM ([12]) · Son onaylanan ayar: Yalnız LTE B([1-9][0-9]?)");
  private final SharedPreferences cells, previous;
  private final String key, pending;
  final int sub, slot;
  LockStore(Context context) {
    int active = SubscriptionManager.getActiveDataSubscriptionId();
    sub = SubscriptionManager.isValidSubscriptionId(active)
        ? active
        : SubscriptionManager.getDefaultDataSubscriptionId();
    slot = SubscriptionManager.getSlotIndex(sub) + 1;
    cells = context.getSharedPreferences("locks", 0);
    previous = context.getSharedPreferences("state", 0);
    key = "sub-" + sub + "-" + slot;
    pending = key + "-pending";
  }
  boolean sameSlot() {
    return slot >= 1 && slot <= 2 && SubscriptionManager.isValidSubscriptionId(sub)
        && slot == SubscriptionManager.getSlotIndex(sub) + 1;
  }
  boolean active() {
    return sameSlot() && sub == SubscriptionManager.getActiveDataSubscriptionId();
  }
  int oldBand() {
    Matcher m = OLD_BAND.matcher(previous.getString("last", ""));
    if (!m.matches() || Integer.parseInt(m.group(1)) != oldSlot())
      return 0;
    int band = Integer.parseInt(m.group(2));
    return band <= 88 ? band : 0;
  }
  int oldSlot() {
    return previous.getInt("slot", 0);
  }
  boolean hasCell() {
    return !cells.getString(key, "").isEmpty() || !cells.getString(pending, "").isEmpty();
  }
  void check(String id) throws IOException {
    if (!id.isEmpty() && !id.equals(cells.getString(key, ""))
        && !id.equals(cells.getString(pending, "")))
      throw new IOException("CHANGED");
  }
  private void save(SharedPreferences.Editor edit) throws IOException {
    if (!edit.commit())
      throw new IOException("STORAGE");
  }
  // Record the intended pair before the write, in case the process is interrupted.
  void prepare(String current, String target) throws IOException {
    check(current);
    SharedPreferences.Editor edit = cells.edit().putString(pending, target);
    // A previous write might have completed before the app could commit its result.
    save(current.isEmpty() ? edit.remove(key) : edit.putString(key, current));
  }
  void applied(String id) throws IOException {
    SharedPreferences.Editor edit = cells.edit().remove(pending);
    save(id.isEmpty() ? edit.remove(key) : edit.putString(key, id));
  }
  void clearBand(int verifiedBand) throws IOException {
    if (slot != oldSlot() || verifiedBand != oldBand())
      throw new IOException("BAND_VERIFY");
    save(previous.edit().remove("last").remove("slot"));
  }
}
