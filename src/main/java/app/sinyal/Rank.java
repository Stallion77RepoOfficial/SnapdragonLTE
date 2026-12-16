package app.sinyal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One decision uses only cells in the latest snapshot. History supplies a jitter penalty. */
final class Rank {
  private static final int[] START = {0, 600, 1200, 1950, 2400, 2650, 2750, 3450, 3800, 4150, 4750,
      5010, 5180, 5280, -1, -1, 5730, 5850, 6000, 6150, 6450, 6600, 7500, 7700, 8040, 8690, 9040,
      9210, 9660, 9770, 9870, 9920, 36000, 36200, 36350, 36950, 37550, 37750, 38250, 38650, 39650,
      41590, 43590, 45590, 46590, 46790, 54540, 55240, 56740, 58240, 59090, 59140, 60140};
  static int band(int ch) {
    if (ch < 0 || ch > 60254 || ch >= 5380 && ch < 5730 || ch > 10359 && ch < 36000)
      return 0;
    for (int i = START.length - 1; i >= 0; i--)
      if (START[i] >= 0 && ch >= START[i])
        return i + 1;
    return 0;
  }
  static String name(String id) {
    String[] parts = id.split(" ");
    int b = band(Integer.parseInt(parts[0]));
    return (b > 0 ? "B" + b + "   " : "") + "EARFCN " + parts[0] + "   PCI " + parts[1];
  }
  static final class Cell {
    final String id;
    final double power, quality;
    double score;
    int samples;
    Cell(String id, double p, double q) {
      this.id = id;
      power = p;
      quality = q;
    }
  }
  static final class Frame {
    String lock = "", serving = "";
    final List<Cell> cells = new ArrayList<>();
    Cell find(String id) {
      for (Cell c : cells)
        if (c.id.equals(id))
          return c;
      return null;
    }
    void add(int ch, int pci, double p, double q) {
      String id = ch + " " + pci;
      if (band(ch) > 0 && pci >= 0 && pci <= 503 && p >= -156 && p <= -30 && q >= -43 && q <= 20
          && find(id) == null)
        cells.add(new Cell(id, p, q));
    }
  }
  private static final class Stats {
    long time;
    int count;
    double power, quality, jitter;
    void update(Cell c, long now) {
      if (count == 0) {
        power = c.power;
        quality = c.quality;
        time = now;
        count = 1;
      } else if (now > time) {
        jitter =
            .65 * jitter + .35 * (Math.abs(power - c.power) + 1.6 * Math.abs(quality - c.quality));
        power = .76 * c.power + .24 * power;
        quality = .76 * c.quality + .24 * quality;
        time = now;
        count++;
      }
      c.samples = count;
      c.score = .72 * power + 2.4 * quality - Math.min(4.5, 1.1 * jitter);
    }
  }
  private final Map<String, Stats> stats = new HashMap<>();
  private String challenger = "";
  void reset() {
    stats.clear();
    challenger = "";
  }
  void sort(Frame f, long now) {
    stats.values().removeIf(x -> now - x.time > 8000);
    for (Cell c : f.cells) {
      stats.computeIfAbsent(c.id, key -> new Stats()).update(c, now);
      if (c.id.equals(f.serving))
        c.score += 3;
    }
    f.cells.sort((a, b) -> Double.compare(b.score, a.score));
  }
  String choose(Frame f, boolean first, boolean badLink, long elapsed) {
    String previous = challenger;
    challenger = "";
    if (f.find(f.serving) == null)
      return "";
    Cell current = f.find(f.lock);
    if (!first && (current == null || elapsed < 2000))
      return "";
    for (Cell c : f.cells) {
      if (c.power < -121 || c.quality < -22 || c.samples < 2)
        continue;
      if (first)
        return c.id;
      if (c.id.equals(f.lock) || c.score - current.score < (badLink ? -2 : 6))
        continue;
      if (c.id.equals(previous))
        return c.id;
      challenger = c.id;
      return "";
    }
    return "";
  }
}
