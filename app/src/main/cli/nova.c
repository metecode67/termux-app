/*
 * nova: command line client for the app's built-in device API.
 *
 * Sends its arguments to the DeviceApiServer running in the app process over a Unix socket and
 * streams the framed response to stdout/stderr, exiting with the command's exit code.
 * See app/src/main/java/com/termux/app/device/DeviceApiProtocol.java for the protocol.
 *
 * This file is packaged in the APK as libnova.so so that Android extracts it as an executable,
 * and is linked into $PREFIX/bin/nova by the app.
 */

#include <errno.h>
#include <signal.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#ifndef DEFAULT_SOCKET_PATH
#error "DEFAULT_SOCKET_PATH must be defined"
#endif

#define PROTOCOL_MAGIC "nova-device-api/1"
#define FRAME_STDOUT 'O'
#define FRAME_STDERR 'E'
#define FRAME_EXIT 'X'
#define FRAME_KEEPALIVE 'K'
#define MAX_FRAME_PAYLOAD (16 * 1024 * 1024)

/* Exit codes from sysexits.h, used for client side failures. */
#define EXIT_UNAVAILABLE 69
#define EXIT_PROTOCOL 76

static int write_all(int fd, const void *buffer, size_t length) {
    const char *data = buffer;
    while (length > 0) {
        ssize_t written = write(fd, data, length);
        if (written < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        data += written;
        length -= (size_t) written;
    }
    return 0;
}

static int send_string(int fd, const char *string) {
    return write_all(fd, string, strlen(string) + 1);
}

/* Returns 1 on success, 0 on end of stream before any byte was read and -1 on error. */
static int read_full(int fd, void *buffer, size_t length) {
    char *data = buffer;
    size_t total = 0;
    while (total < length) {
        ssize_t count = read(fd, data + total, length - total);
        if (count < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (count == 0) return total == 0 ? 0 : -1;
        total += (size_t) count;
    }
    return 1;
}

static int connect_to_server(const char *path) {
    struct sockaddr_un address;
    memset(&address, 0, sizeof(address));
    address.sun_family = AF_UNIX;
    if (strlen(path) >= sizeof(address.sun_path)) {
        fprintf(stderr, "nova: socket path is too long: %s\n", path);
        return -1;
    }
    strcpy(address.sun_path, path);

    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        fprintf(stderr, "nova: failed to create socket: %s\n", strerror(errno));
        return -1;
    }
    if (connect(fd, (struct sockaddr *) &address, sizeof(address)) < 0) {
        fprintf(stderr, "nova: could not reach the app at %s: %s\n"
                        "nova: make sure the app is running, then try again.\n", path, strerror(errno));
        close(fd);
        return -1;
    }
    return fd;
}

int main(int argc, char **argv) {
    /* Report write errors instead of being killed, like when piping into `head`. */
    signal(SIGPIPE, SIG_IGN);

    const char *path = getenv("NOVA_DEVICE_API_SOCKET");
    if (path == NULL || path[0] == '\0') path = DEFAULT_SOCKET_PATH;

    int fd = connect_to_server(path);
    if (fd < 0) return EXIT_UNAVAILABLE;

    if (send_string(fd, PROTOCOL_MAGIC) < 0 ||
        send_string(fd, isatty(STDOUT_FILENO) ? "tty=1" : "tty=0") < 0 ||
        send_string(fd, "--") < 0) {
        fprintf(stderr, "nova: failed to send request: %s\n", strerror(errno));
        return EXIT_UNAVAILABLE;
    }
    for (int i = 1; i < argc; i++) {
        if (send_string(fd, argv[i]) < 0) {
            fprintf(stderr, "nova: failed to send request: %s\n", strerror(errno));
            return EXIT_UNAVAILABLE;
        }
    }
    shutdown(fd, SHUT_WR);

    static char payload[64 * 1024];
    while (1) {
        unsigned char header[5];
        int result = read_full(fd, header, sizeof(header));
        if (result <= 0) {
            fprintf(stderr, "nova: connection to the app closed unexpectedly\n");
            return EXIT_PROTOCOL;
        }

        uint32_t length = ((uint32_t) header[1] << 24) | ((uint32_t) header[2] << 16) |
                          ((uint32_t) header[3] << 8) | (uint32_t) header[4];
        if (length > MAX_FRAME_PAYLOAD) {
            fprintf(stderr, "nova: invalid response from the app\n");
            return EXIT_PROTOCOL;
        }

        if (header[0] == FRAME_EXIT) {
            unsigned char exit_code = 1;
            if (length != 1 || read_full(fd, &exit_code, 1) != 1) {
                fprintf(stderr, "nova: invalid response from the app\n");
                return EXIT_PROTOCOL;
            }
            return exit_code;
        }

        /* Keepalive and unknown (future) frame payloads are read and discarded. */
        int out_fd = header[0] == FRAME_STDOUT ? STDOUT_FILENO :
                     header[0] == FRAME_STDERR ? STDERR_FILENO : -1;
        while (length > 0) {
            size_t chunk = length < sizeof(payload) ? length : sizeof(payload);
            if (read_full(fd, payload, chunk) != 1) {
                fprintf(stderr, "nova: connection to the app closed unexpectedly\n");
                return EXIT_PROTOCOL;
            }
            /* Stop when the reader of our output has gone away; closing the socket tells the app. */
            if (out_fd >= 0 && write_all(out_fd, payload, chunk) < 0) return 1;
            length -= (uint32_t) chunk;
        }
    }
}
