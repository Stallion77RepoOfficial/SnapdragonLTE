// LTE operations shared by the Android binary and host-side modem tests.
#include "bands.h"
#include "transport.h"

static unsigned u32(const U* v) { return u16(v) + (u16(v + 2) << 16); }
static int channel = -1, pci = -1;
static void lockstate(void) {
  call(NAS, 0xd7, NULL, 0);
  int size;
  const U* lock = find(0x10, &size);
  channel = pci = -1;
  if (lock && (!size || size != 1 + 4 * lock[0])) fail("UNSUPPORTED_LIST");
  if (lock && lock[0] > 1) fail("CUSTOM_LIST");
  if (lock && lock[0]) {
    channel = u16(lock + 3);
    pci = u16(lock + 1);
    if (pci > 503 || channel == 65535) fail("CUSTOM_LOCK");
  }
  printf("LOCK %d %d\n", channel, pci);
}
static Bands hardware_bands(void) {
  call(DMS, 0x45, NULL, 0);
  Bands mask = {0};
  int n;
  const U* v = find(0x10, &n);
  if (v) {
    if (n != 8) fail("BAND_INFO");
    memcpy(mask.lte, v, 8);
  }
  v = find(0x12, &n);
  if (v && !list_to_mask(&mask, v, n)) fail("BAND_INFO");
  return mask;
}
static Bands preferences(void) {
  call(NAS, 0x34, NULL, 0);
  Bands out = {0};
  int n, m;
  const U *lte = find(0x15, &n), *extended = find(0x23, &m);
  if (extended) {
    if (m != 32) fail("BAND_INFO");
    memcpy(out.lte, extended, 32);
    out.extended = 1;
  } else if (lte && n == 8)
    memcpy(out.lte, lte, 8);
  else
    fail("BAND_INFO");
  return out;
}
static void restore_lte(int expected) {
  if (expected < 1 || expected > 88) fail("BAND_INFO");
  Bands hw = hardware_bands();
  lockstate();
  if (channel != -1) fail("BAND_CELL");
  Bands prior = preferences();
  enum Plan action = plan(&prior, &hw, expected);
  if (action == SKIP_UNSUPPORTED) fail("BAND_INFO");
  if (action == SKIP_OTHER) fail("BAND_OTHER");
  int matches = action == ALREADY_OPEN ? 1 : 0;
  if (action == OPEN_LTE) {
    U msg[39];
    int size = preference_request(msg, &hw, &prior);
    call(NAS, 0x33, msg, size);
  }
  // Require two consecutive band readings and confirm no new cell lock
  // appeared.
  for (int i = 0; i < 5; i++) {
    usleep(180000);
    Bands current = preferences();
    if (covers(&current, &hw)) {
      if (++matches == 2) {
        lockstate();
        if (channel != -1) fail("BAND_CELL");
        puts(action == OPEN_LTE ? "BANDS RESTORED" : "BANDS OPEN");
        return;
      }
    } else
      matches = 0;
  }
  fail("BAND_VERIFY");
}
typedef struct {
  int ch, pci, visible;
} Target;
static void group(unsigned ch, int count, const U* row, Target* target) {
  for (int i = 0; i < count; i++, row += 10) {
    int p = u16(row), q = (int16_t)u16(row + 2), power = (int16_t)u16(row + 4);
    if (p <= 503 && ch < 65535 && power >= -1560 && power <= -300 &&
        q >= -430 && q <= 200) {
      if (!target)
        printf("CELL %u %d %d %d\n", ch, p, power, q);
      else if (p == target->pci && ch == (unsigned)target->ch)
        target->visible = 1;
    }
  }
}
static void scan(Target* target) {
  call(NAS, 0x43, NULL, 0);
  int n, m;
  const U *s = find(0x13, &n), *ext = find(0x27, &m);
  if (n >= 19 && n == 19 + 10 * s[18] && (!ext || m == 4)) {
    unsigned ch = m == 4 ? u32(ext) : u16(s + 10);
    if (!target) printf("MAIN %u %u\n", ch, u16(s + 12));
    group(ch, s[18], s + 19, target);
  }
  s = find(0x14, &n);
  ext = find(0x28, &m);
  if (n >= 2 && (!ext || (m == 1 + 4 * s[1] && s[1] == ext[0]))) {
    int off = 2;
    for (int i = 0; i < s[1] && off + 6 <= n; i++) {
      int count = s[off + 5];
      if (off + 6 + count * 10 > n) break;
      group(ext ? u32(ext + 1 + 4 * i) : u16(s + off), count, s + off + 6,
            target);
      off += 6 + 10 * count;
    }
  }
}
int main(int argc, char** argv) {
  setvbuf(stdout, NULL, _IOLBF, 0);
  if (argc != 2 || (strcmp(argv[1], "1") && strcmp(argv[1], "2"))) return 1;
  U binding[] = {1, 1, 0, argv[1][0] - '1'};
  call(NAS, 0x45, binding, sizeof(binding));
  char line[96];
  while (fgets(line, sizeof(line), stdin)) {
    if (!strcmp(line, "STATE\n") || !strcmp(line, "READ\n")) {
      lockstate();
      if (line[0] == 'R') scan(NULL);
      puts("END");
      continue;
    }
    int expected;
    char extra;
    if (sscanf(line, "RESTORE %d %c", &expected, &extra) == 1) {
      restore_lte(expected);
      puts("END");
      continue;
    }
    int oldch, oldpci;
    Target target = {0};
    if (sscanf(line, "MOVE %d %d %d %d %c", &oldch, &oldpci, &target.ch,
               &target.pci, &extra) != 4)
      fail("INPUT");
    lockstate();
    if (channel != oldch || pci != oldpci) fail("CHANGED");
    U request[14] = {1, 1, 0, 0};
    int pos = 4;
    if (target.ch != -1 || target.pci != -1) {
      if (target.ch < 0 || target.ch >= 65535 || target.pci < 0 ||
          target.pci > 503)
        fail("RANGE");
      scan(&target);
      if (!target.visible) {
        // No write occurred. Keep the session alive for a fresh Auto Mode scan.
        puts("ERR STALE");
        continue;
      }
      lockstate();
      if (channel != oldch || pci != oldpci) fail("CHANGED");
      request[1] = 7;
      request[3] = 1;
      put(request + 4, target.pci);
      put(request + 6, target.ch);
      pos = 10;
    }
    request[pos] = 0x10;
    request[pos + 1] = 1;
    request[pos + 3] = 1;
    call(NAS, 0xd8, request, pos + 4);
    for (int retry = 0; retry < 4; retry++) {
      if (retry) usleep(65000);
      lockstate();
      if (channel == target.ch && pci == target.pci) break;
      if (channel != oldch || pci != oldpci) fail("CHANGED");
    }
    if (channel != target.ch || pci != target.pci) fail("VERIFY");
    puts("END");
  }
  return 0;
}
