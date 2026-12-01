package com.termux.app.device;

import androidx.annotation.NonNull;

import java.util.List;

/** A group of {@code nova} subcommands, like {@code nova ble ...}. */
public interface CommandGroup {

    /** The name used on the command line, like {@code ble}. */
    @NonNull String name();

    /** A one line description shown in the top level help. */
    @NonNull String summary();

    /** The full usage text of the group. */
    @NonNull String help();

    /**
     * Run a subcommand. Results are written to {@link CommandContext#out}.
     *
     * @param args The arguments after the group name, with global flags like {@code --json} removed.
     */
    void run(@NonNull CommandContext ctx, @NonNull List<String> args) throws CommandException;

}
