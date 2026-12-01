package com.termux.app.device;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wire protocol between the {@code nova} command line client and the {@link DeviceApiServer}.
 *
 * <h3>Request (client to server)</h3>
 * A sequence of NUL terminated UTF-8 strings, after which the client shuts down the write side of
 * the socket:
 * <pre>
 *   MAGIC \0 key=value \0 ... -- \0 arg1 \0 arg2 \0 ...
 * </pre>
 * The {@code key=value} pairs carry client metadata like whether stdout is a tty.
 *
 * <h3>Response (server to client)</h3>
 * A sequence of frames, each a 1 byte type, a 4 byte big endian payload length and the payload.
 * Output frames are written to the client's stdout/stderr as soon as they arrive, which allows
 * streaming long running commands like scans. The {@link #FRAME_EXIT} frame ends the response and
 * carries the exit code. {@link #FRAME_KEEPALIVE} frames are ignored by the client but let the
 * server notice if the client went away (like after Ctrl-C), so it can stop radio activity.
 */
public final class DeviceApiProtocol {

    /** First string of a request, used to detect client/server version mismatches. */
    public static final String MAGIC = "nova-device-api/1";

    /** Separator between request metadata and command arguments. */
    public static final String ARGS_SEPARATOR = "--";

    /** Metadata key set to "1" if the client's stdout is a terminal. */
    public static final String META_IS_TTY = "tty";

    public static final byte FRAME_STDOUT = 'O';
    public static final byte FRAME_STDERR = 'E';
    public static final byte FRAME_EXIT = 'X';
    public static final byte FRAME_KEEPALIVE = 'K';

    public static final int FRAME_HEADER_SIZE = 5;

    /** Max payload of a single output frame. Larger output is split into multiple frames. */
    public static final int MAX_FRAME_PAYLOAD = 64 * 1024;

    /** Max size of a request, to protect the server from misbehaving clients. */
    public static final int MAX_REQUEST_SIZE = 256 * 1024;

    private DeviceApiProtocol() {}

    /** A parsed client request. */
    public static final class Request {
        @NonNull public final Map<String, String> metadata;
        @NonNull public final List<String> args;

        public Request(@NonNull Map<String, String> metadata, @NonNull List<String> args) {
            this.metadata = metadata;
            this.args = args;
        }

        public boolean isTty() {
            return "1".equals(metadata.get(META_IS_TTY));
        }
    }

    /** Thrown if a request is malformed. */
    public static final class ProtocolException extends Exception {
        public ProtocolException(String message) {
            super(message);
        }
    }

    /** Encode a request. Used by tests and documents the format the native client implements. */
    @NonNull
    public static byte[] encodeRequest(@NonNull Map<String, String> metadata, @NonNull List<String> args) {
        StringBuilder sb = new StringBuilder();
        sb.append(MAGIC).append('\0');
        for (Map.Entry<String, String> entry : metadata.entrySet())
            sb.append(entry.getKey()).append('=').append(entry.getValue()).append('\0');
        sb.append(ARGS_SEPARATOR).append('\0');
        for (String arg : args)
            sb.append(arg).append('\0');
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Decode a request received from a client. */
    @NonNull
    public static Request decodeRequest(@NonNull byte[] data, int length) throws ProtocolException {
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < length; i++) {
            if (data[i] == 0) {
                parts.add(new String(data, start, i - start, StandardCharsets.UTF_8));
                start = i + 1;
            }
        }
        if (start != length)
            throw new ProtocolException("Request is not NUL terminated");
        if (parts.isEmpty() || !MAGIC.equals(parts.get(0)))
            throw new ProtocolException("Unsupported client protocol, expected \"" + MAGIC + "\". " +
                "Reinstall or restart the app so the client and app versions match.");

        Map<String, String> metadata = new LinkedHashMap<>();
        int index = 1;
        for (; index < parts.size(); index++) {
            String part = parts.get(index);
            if (ARGS_SEPARATOR.equals(part)) break;
            int equals = part.indexOf('=');
            if (equals <= 0)
                throw new ProtocolException("Invalid request metadata \"" + part + "\"");
            metadata.put(part.substring(0, equals), part.substring(equals + 1));
        }
        if (index >= parts.size())
            throw new ProtocolException("Request is missing the arguments separator");

        return new Request(metadata, new ArrayList<>(parts.subList(index + 1, parts.size())));
    }

    /** Encode a single frame. */
    @NonNull
    public static byte[] encodeFrame(byte type, @NonNull byte[] payload, int offset, int length) {
        byte[] frame = new byte[FRAME_HEADER_SIZE + length];
        frame[0] = type;
        frame[1] = (byte) (length >>> 24);
        frame[2] = (byte) (length >>> 16);
        frame[3] = (byte) (length >>> 8);
        frame[4] = (byte) length;
        System.arraycopy(payload, offset, frame, FRAME_HEADER_SIZE, length);
        return frame;
    }

    @NonNull
    public static byte[] encodeExitFrame(int exitCode) {
        return encodeFrame(FRAME_EXIT, new byte[]{(byte) sanitizeExitCode(exitCode)}, 0, 1);
    }

    /** Exit codes must be in 0-255 for shells, anything else is reported as a generic failure. */
    public static int sanitizeExitCode(int exitCode) {
        return (exitCode < 0 || exitCode > 255) ? 1 : exitCode;
    }

}
