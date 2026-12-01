package com.termux.app.device;

import android.content.Context;
import android.os.SystemClock;

import androidx.annotation.NonNull;

import java.util.List;
import java.util.Map;

/** State of a single {@code nova} command invocation, passed to command handlers. */
public final class CommandContext {

    /** Interval at which long running commands check that the client is still connected. */
    public static final long KEEPALIVE_INTERVAL_MS = 500;

    @NonNull public final Context context;
    @NonNull public final CommandOutput out;
    /** If output should be JSON instead of human readable text. Set by the global {@code --json} flag. */
    public final boolean json;
    /** If the client's stdout is a terminal. */
    public final boolean tty;

    public CommandContext(@NonNull Context context, @NonNull CommandOutput out, boolean json, boolean tty) {
        this.context = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.out = out;
        this.json = json;
        this.tty = tty;
    }

    /** Print a result object, as pretty JSON or aligned text. */
    public void emit(@NonNull Map<String, ?> result) {
        out.print(json ? Json.toPrettyJson(result) + "\n" : TextFormat.keyValues(result));
    }

    /** Print a list result, as a JSON array or a text table. */
    public void emitTable(@NonNull List<? extends Map<String, ?>> rows, @NonNull String[] keys,
                          @NonNull String[] headers, @NonNull String emptyMessage) {
        if (json) {
            out.println(Json.toPrettyJson(rows));
        } else if (rows.isEmpty()) {
            out.printlnErr(emptyMessage);
        } else {
            out.print(TextFormat.table(rows, keys, headers));
        }
    }

    /** Print one item of a streamed result, as a JSON line or the given text line. */
    public void emitStreamItem(@NonNull Map<String, ?> item, @NonNull String textLine) {
        out.println(json ? Json.toJson(item) : textLine);
    }

    /** Print an informational message to stderr, so it does not mix with machine readable stdout. */
    public void info(@NonNull String message) {
        out.printlnErr(message);
    }

    /**
     * Sleep while checking that the client is still connected.
     *
     * @throws CommandException with {@link CommandException#EXIT_INTERRUPTED} if the client is gone.
     */
    public void sleep(long millis) throws CommandException {
        long end = SystemClock.elapsedRealtime() + millis;
        long remaining;
        while ((remaining = end - SystemClock.elapsedRealtime()) > 0) {
            try {
                Thread.sleep(Math.min(remaining, KEEPALIVE_INTERVAL_MS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CommandException(CommandException.EXIT_INTERRUPTED, "Interrupted");
            }
            ensureConnected();
        }
    }

    /** @throws CommandException with {@link CommandException#EXIT_INTERRUPTED} if the client is gone. */
    public void ensureConnected() throws CommandException {
        if (!out.keepAlive())
            throw new CommandException(CommandException.EXIT_INTERRUPTED, "Client disconnected");
    }

}
