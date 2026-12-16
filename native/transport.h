#ifndef CELLLOCK_TRANSPORT_H
#define CELLLOCK_TRANSPORT_H
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
typedef uint8_t U;
enum { DMS = 2, NAS = 3 };
static inline unsigned u16(const U* p) { return p[0] | (unsigned)p[1] << 8; }
static inline void put(U* p, unsigned v) {
  p[0] = v & 255;
  p[1] = (v >> 8) & 255;
}
static inline _Noreturn void fail(const char* why) {
  printf("ERR %s\n", why);
  exit(1);
}
void call(unsigned service, unsigned msg, const U* payload, int size);
const U* find(int type, int* size);
#endif
