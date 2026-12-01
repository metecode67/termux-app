package com.termux.app.device;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;

/**
 * Writes framed output for a single {@code nova} command invocation. All methods are thread safe
 * since callbacks of Android APIs may arrive on other threads than the one running the command.
 *
 * Once a send fails, the client is considered gone and {@link #isClosed()} returns {@code true},
 * which long running commands poll to stop scans and notifications.
 */
public final class CommandOutput {

    /** Destination of encoded frames, normally the client socket. */
    public interface FrameSink {
        /** Send all bytes of the frame. Return {@code false} if the client is gone. */
        boolean send(@NonNull byte[] frame);
    }

    @NonNull private final FrameSink mSink;
    private volatile boolean mClosed;
    private boolean mExitSent;

    public CommandOutput(@NonNull FrameSink sink) {
        mSink = sink;
    }

    public void print(@NonNull String text) {
        write(DeviceApiProtocol.FRAME_STDOUT, text);
    }

    public void println(@NonNull String text) {
        write(DeviceApiProtocol.FRAME_STDOUT, text + "\n");
    }

    public void printErr(@NonNull String text) {
        write(DeviceApiProtocol.FRAME_STDERR, text);
    }

    public void printlnErr(@NonNull String text) {
        write(DeviceApiProtocol.FRAME_STDERR, text + "\n");
    }

    /**
     * Send a frame the client ignores, to detect if it has disconnected.
     *
     * @return Returns {@code true} if the client is still connected.
     */
    public synchronized boolean keepAlive() {
        if (mClosed) return false;
        sendFrame(DeviceApiProtocol.encodeFrame(DeviceApiProtocol.FRAME_KEEPALIVE, new byte[0], 0, 0));
        return !mClosed;
    }

    /** Send the exit code. Only the first call has an effect. */
    public synchronized void exit(int exitCode) {
        if (mExitSent) return;
        mExitSent = true;
        if (!mClosed) sendFrame(DeviceApiProtocol.encodeExitFrame(exitCode));
    }

    public boolean isClosed() {
        return mClosed;
    }

    private synchronized void write(byte type, @NonNull String text) {
        if (mClosed || mExitSent || text.isEmpty()) return;
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        for (int offset = 0; offset < bytes.length && !mClosed; offset += DeviceApiProtocol.MAX_FRAME_PAYLOAD) {
            int length = Math.min(DeviceApiProtocol.MAX_FRAME_PAYLOAD, bytes.length - offset);
            sendFrame(DeviceApiProtocol.encodeFrame(type, bytes, offset, length));
        }
    }

    private void sendFrame(@NonNull byte[] frame) {
        if (!mSink.send(frame)) mClosed = true;
    }

}
