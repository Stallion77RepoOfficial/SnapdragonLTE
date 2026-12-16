package app.sinyal;

/** Keep short handovers separate from persistent data loss. Elapsed times are monotonic. */
final class LinkWatch {
  private long missingSince = -1;
  private long quietUntil;
  private int strikes;
  private double baseline;
  boolean connected(boolean matches, boolean online, long now) {
    if (matches && online) {
      missingSince = -1;
      return true;
    }
    if (missingSince < 0)
      missingSince = now;
    return false;
  }
  boolean lost(long now) {
    return missingSince >= 0 && now - missingSince >= 4200;
  }
  void latency(long ms) {
    if (ms < 0 || ms > Math.max(250, baseline * 3)) {
      strikes++;
      return;
    }
    baseline = baseline == 0 ? ms : baseline * .8 + ms * .2;
    strikes = 0;
  }
  void clear() {
    skipProbe();
    missingSince = -1;
  }
  void skipProbe() {
    strikes = 0;
    baseline = 0;
  }
  boolean slow() {
    return strikes >= 2;
  }
  boolean releaseForLatency(long dwell) {
    return strikes >= 3 && dwell >= 4500;
  }
  void backoff(long now) {
    clear();
    quietUntil = now + 12000;
  }
  boolean resting(long now) {
    return now < quietUntil;
  }
}
