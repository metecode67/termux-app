package com.termux.app.device;

import androidx.annotation.NonNull;

/** A failure of a device command, with the exit code to return to the shell. */
public final class CommandException extends Exception {

    public static final int EXIT_FAILURE = 1;
    public static final int EXIT_USAGE = 2;
    public static final int EXIT_PERMISSION = 3;
    /** Hardware missing, or disabled like Bluetooth or Wi-Fi being turned off. */
    public static final int EXIT_UNAVAILABLE = 4;
    public static final int EXIT_TIMEOUT = 5;
    /** Client disconnected, like after Ctrl-C. Nothing is printed for it. */
    public static final int EXIT_INTERRUPTED = 130;

    public final int exitCode;

    public CommandException(int exitCode, @NonNull String message) {
        super(message);
        this.exitCode = exitCode;
    }

    @NonNull
    public static CommandException usage(@NonNull String message) {
        return new CommandException(EXIT_USAGE, message);
    }

    @NonNull
    public static CommandException failure(@NonNull String message) {
        return new CommandException(EXIT_FAILURE, message);
    }

    @NonNull
    public static CommandException unavailable(@NonNull String message) {
        return new CommandException(EXIT_UNAVAILABLE, message);
    }

    @NonNull
    public static CommandException timeout(@NonNull String message) {
        return new CommandException(EXIT_TIMEOUT, message);
    }

    @NonNull
    public static CommandException permission(@NonNull String message) {
        return new CommandException(EXIT_PERMISSION, message);
    }

}
