// Limited migration of a recorded LTE-only selection. No hardware or SIM IDs.
#ifndef CELLLOCK_BANDS_H
#define CELLLOCK_BANDS_H
#include <stdint.h>
#include <string.h>
typedef struct {
  uint8_t lte[32];
  int extended;
} Bands;
static int enabled(const Bands* b, int band) {
  return band > 0 && band <= 256 &&
         (b->lte[(band - 1) / 8] & (1u << ((band - 1) % 8)));
}
static int total(const Bands* b) {
  int n = 0;
  for (size_t i = 0; i < sizeof(b->lte); ++i)
    n += __builtin_popcount(b->lte[i]);
  return n;
}
static int list_to_mask(Bands* dst, const uint8_t* list, int size) {
  if (!list || size < 2) return 0;
  unsigned count = list[0] + 256u * list[1];
  if (count > 256 || size != 2 + 2 * (int)count) return 0;
  for (unsigned i = 0; i < count; ++i) {
    unsigned band = list[2 * i + 2] + 256u * list[2 * i + 3];
    if (!band || band > 256) return 0;
    dst->lte[(band - 1) / 8] |= 1u << ((band - 1) % 8);
  }
  return 1;
}
static int covers(const Bands* current, const Bands* hardware) {
  for (unsigned i = 0; i < sizeof(current->lte); ++i)
    if ((current->lte[i] & hardware->lte[i]) != hardware->lte[i]) return 0;
  return 1;
}
enum Plan { SKIP_UNSUPPORTED, SKIP_OTHER, ALREADY_OPEN, OPEN_LTE };
static enum Plan plan(const Bands* current, const Bands* hardware,
                      int expected) {
  int count = total(current);
  if (!enabled(hardware, expected) || total(hardware) < 2 || count == 0)
    return SKIP_UNSUPPORTED;
  if (covers(current, hardware)) return ALREADY_OPEN;
  if (count != 1 || !enabled(current, expected)) return SKIP_OTHER;
  if (!current->extended)
    for (size_t i = 8; i < sizeof(hardware->lte); i++)
      if (hardware->lte[i]) return SKIP_UNSUPPORTED;
  return OPEN_LTE;
}
static int preference_request(uint8_t out[39], const Bands* hardware,
                              const Bands* current) {
  // Use a single band preference. Never write mode, operator, roaming or cell
  // selection.
  int bytes = current->extended ? 32 : 8;
  out[0] = 0x17;
  out[1] = 1;
  out[2] = 0;
  out[3] = 1;
  out[4] = current->extended ? 0x24 : 0x15;
  out[5] = bytes;
  out[6] = 0;
  memcpy(out + 7, hardware->lte, bytes);
  return 7 + bytes;
}
#endif
