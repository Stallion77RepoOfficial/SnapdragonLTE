// Bounded QMI transactions over the phone's local QRTR modem bus.
#include <linux/qrtr.h>
#include <poll.h>
#include <sys/socket.h>
#include <time.h>

#include "transport.h"

static int tid;
static U reply[16384];
static int len;
static int64_t millis(void) {
  struct timespec t;
  if (clock_gettime(CLOCK_MONOTONIC, &t)) fail("TIMEOUT");
  return (int64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}
static int incoming(int s, int64_t deadline) {
  int64_t left = deadline - millis();
  struct pollfd f = {.fd = s, .events = POLLIN};
  return left > 0 && poll(&f, 1, (int)left) > 0 && (f.revents & POLLIN);
}
static int discover(unsigned service) {
  struct sockaddr_qrtr local = {0};
  socklen_t n = sizeof(local);
  int s = socket(AF_QIPCRTR, SOCK_DGRAM | SOCK_CLOEXEC, 0);
  if (s < 0) fail("QRTR");
  if (getsockname(s, (void*)&local, &n)) fail("ADDRESS");
  local.sq_port = QRTR_PORT_CTRL;
  struct qrtr_ctrl_pkt query = {.cmd = QRTR_TYPE_NEW_LOOKUP,
                                .server = {.service = service, .instance = 1}};
  if (sendto(s, &query, sizeof(query), 0, (void*)&local, sizeof(local)) !=
      (ssize_t)sizeof(query))
    fail("LOOKUP");
  const int64_t deadline = millis() + 600;
  while (incoming(s, deadline)) {
    struct qrtr_ctrl_pkt r;
    if (recv(s, &r, sizeof(r), 0) != sizeof(r) || r.cmd != QRTR_TYPE_NEW_SERVER)
      continue;
    if (!r.server.port) break;
    if (r.server.service != service || r.server.instance != 1) continue;
    close(s);
    struct sockaddr_qrtr peer = {.sq_family = AF_QIPCRTR,
                                 .sq_node = r.server.node,
                                 .sq_port = r.server.port};
    int fd = socket(AF_QIPCRTR, SOCK_DGRAM | SOCK_CLOEXEC, 0);
    if (fd < 0 || connect(fd, (void*)&peer, sizeof(peer))) fail("CONNECT");
    return fd;
  }
  fail(service == DMS ? "BAND_INFO" : "NAS");
}
const U* find(int type, int* size) {
  *size = 0;
  for (int i = 7; i + 3 <= len;) {
    int m = u16(reply + i + 1);
    if (reply[i] == type) {
      *size = m;
      return reply + i + 3;
    }
    i += 3 + m;
  }
  return NULL;
}
void call(unsigned service, unsigned msg, const U* payload, int size) {
  static int nas = -1, dms = -1;
  int* client = service == DMS ? &dms : &nas;
  if (*client < 0) *client = discover(service);
  int fd = *client;
  U buf[128] = {0};
  if (size < 0 || (size_t)size > sizeof(buf) - 7) fail("SIZE");
  tid = tid % 65535 + 1;
  put(buf + 1, tid);
  put(buf + 3, msg);
  put(buf + 5, size);
  if (size) memcpy(buf + 7, payload, size);
  if (send(fd, buf, size + 7, 0) != size + 7) fail("SEND");
  const int64_t deadline = millis() + 1200;
  while (incoming(fd, deadline)) {
    len = recv(fd, reply, sizeof(reply), 0);
    if (len < 7 || reply[0] != 2 || u16(reply + 3) != msg ||
        u16(reply + 1) != (unsigned)tid)
      continue;
    if ((unsigned)len != 7 + u16(reply + 5)) fail("LENGTH");
    for (int p = 7; p < len;) {
      if (len - p < 3 || u16(reply + p + 1) > (unsigned)(len - p - 3))
        fail("FORMAT");
      p += 3 + u16(reply + p + 1);
    }
    int n;
    const U* res = find(2, &n);
    if (n != 4) fail("RESULT");
    if (u16(res)) {
      unsigned error = u16(res + 2);
      // A handover can briefly leave the cell query without a serving network.
      // Treat only that read as empty. Never suppress a lock or write failure.
      if (service == NAS && msg == 0x43 && error == 13) {
        len = 0;
        return;
      }
      printf("ERR QMI_%u_%x_%u\n", service, msg, error);
      exit(2);
    }
    return;
  }
  fail("TIMEOUT");
}
