package app.sinyal;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** A single session has one SIM and a private command pipe to the native helper. */
final class Modem implements Closeable {
  private static final Pattern PAIR = Pattern.compile("[0-9]{1,5} [0-9]{1,3}");
  private static final String UNLOCKED = "-1 -1";
  private final Process child;
  private final BufferedReader from;
  private final BufferedWriter to;
  Modem(String libraryDir, int slot) throws IOException {
    File executable = new File(libraryDir, "libcelllock.so");
    if (!executable.canExecute() || slot < 1 || slot > 2 || executable.getPath().contains("'"))
      throw new IOException("ABI");
    try {
      child = new ProcessBuilder("su", "-c", "exec '" + executable.getPath() + "' " + slot)
                  .redirectErrorStream(true)
                  .start();
    } catch (IOException e) {
      throw new IOException("ROOT", e);
    }
    from = new BufferedReader(
        new InputStreamReader(child.getInputStream(), StandardCharsets.US_ASCII));
    to = new BufferedWriter(
        new OutputStreamWriter(child.getOutputStream(), StandardCharsets.US_ASCII));
  }
  private Rank.Frame command(String request) throws IOException {
    to.write(request);
    to.newLine();
    to.flush();
    Rank.Frame f = new Rank.Frame();
    boolean gotLock = false;
    boolean bands = request.startsWith("RESTORE ");
    boolean confirmed = false;
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(bands ? 12 : 8);
    // A 16 KiB modem frame can contain over 1,600 ten-byte cell records.
    for (int i = 0; i < 1650; i++) {
      while (true) {
        if (System.nanoTime() >= deadline)
          throw new IOException("TIMEOUT");
        if (from.ready())
          break;
        if (!child.isAlive())
          throw new IOException("ROOT");
        try {
          Thread.sleep(5);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new InterruptedIOException();
        }
      }
      String line = from.readLine();
      if (line == null)
        throw new IOException("ROOT");
      if (line.equals("END")) {
        if (!gotLock || bands && !confirmed)
          throw new IOException("VERIFY");
        return f;
      }
      String[] parts = line.split(" ");
      try {
        switch (parts[0]) {
          case "ERR":
            throw new IOException(parts[1]);
          case "BANDS":
            confirmed = parts[1].equals("OPEN") || parts[1].equals("RESTORED");
            break;
          case "MAIN":
            f.serving = parts[1] + " " + parts[2];
            break;
          case "LOCK":
            String value = parts[1] + " " + parts[2];
            if (!value.equals(UNLOCKED) && !valid(value))
              throw new IOException("FORMAT");
            f.lock = value.equals(UNLOCKED) ? "" : value;
            gotLock = true;
            break;
          case "CELL":
            f.add(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]),
                Integer.parseInt(parts[3]) / 10., Integer.parseInt(parts[4]) / 10.);
            break;
        }
      } catch (NumberFormatException | IndexOutOfBoundsException bad) {
        throw new IOException("FORMAT", bad);
      }
    }
    throw new IOException("FORMAT");
  }
  static boolean valid(String id) {
    if (id == null || !PAIR.matcher(id).matches())
      return false;
    String[] pair = id.split(" ");
    return Integer.parseInt(pair[0]) < 65535 && Integer.parseInt(pair[1]) <= 503;
  }
  String lock() throws IOException {
    return command("STATE").lock;
  }
  Rank.Frame read() throws IOException {
    return command("READ");
  }
  void restore(int band) throws IOException {
    if (band < 1 || band > 88)
      throw new IOException("BAND_INFO");
    if (!command("RESTORE " + band).lock.isEmpty())
      throw new IOException("BAND_VERIFY");
  }
  private static String pair(String id) throws IOException {
    if (id.isEmpty())
      return UNLOCKED;
    if (!valid(id))
      throw new IOException("FORMAT");
    return id;
  }
  void move(String from, String to) throws IOException {
    Rank.Frame answer = command("MOVE " + pair(from) + " " + pair(to));
    if (!answer.lock.equals(to))
      throw new IOException("VERIFY");
  }
  @Override
  public void close() {
    try {
      to.close();
    } catch (IOException ignored) {
    }
    try {
      from.close();
    } catch (IOException ignored) {
    }
    try {
      if (!child.waitFor(200, TimeUnit.MILLISECONDS))
        child.destroy();
    } catch (InterruptedException e) {
      child.destroy();
      Thread.currentThread().interrupt();
    }
  }
}
