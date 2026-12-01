package com.termux.app.device;

import android.content.Context;

import androidx.annotation.NonNull;

import com.termux.BuildConfig;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dispatches {@code nova} commands to their {@link CommandGroup} and maps failures to exit codes. */
public final class CommandRouter {

    private static final String LOG_TAG = "DeviceCommandRouter";

    @NonNull private final Map<String, CommandGroup> mGroups = new LinkedHashMap<>();
    @NonNull private final Map<String, String> mAliases = new LinkedHashMap<>();

    public CommandRouter(@NonNull List<CommandGroup> groups) {
        for (CommandGroup group : groups) mGroups.put(group.name(), group);
        mAliases.put("bluetooth", "bt");
        mAliases.put("wlan", "wifi");
        mAliases.put("network", "net");
        mAliases.put("permissions", "perm");
        mAliases.put("permission", "perm");
    }

    /**
     * Run a command.
     *
     * @return The exit code.
     */
    public int run(@NonNull Context context, @NonNull List<String> rawArgs, boolean tty, @NonNull CommandOutput out) {
        List<String> args = new ArrayList<>();
        boolean json = false;
        boolean help = false;
        boolean seenSeparator = false;
        for (String arg : rawArgs) {
            if (!seenSeparator && arg.equals("--json")) json = true;
            else if (!seenSeparator && (arg.equals("--help") || arg.equals("-h"))) help = true;
            else {
                if (arg.equals("--")) seenSeparator = true;
                args.add(arg);
            }
        }

        CommandContext ctx = new CommandContext(context, out, json, tty);

        if (args.isEmpty() || args.get(0).equals("help")) {
            CommandGroup group = args.size() > 1 ? findGroup(args.get(1)) : null;
            out.print(group != null ? group.help() : topLevelHelp());
            return 0;
        }

        String name = args.get(0);
        if (name.equals("version")) {
            Map<String, Object> version = new LinkedHashMap<>();
            version.put("app", TermuxConstants.TERMUX_APP_NAME);
            version.put("version", BuildConfig.VERSION_NAME);
            version.put("protocol", DeviceApiProtocol.MAGIC);
            ctx.emit(version);
            return 0;
        }

        CommandGroup group = findGroup(name);
        if (group == null) {
            out.printlnErr(DeviceApi.CLI_NAME + ": unknown command \"" + name + "\"\n");
            out.printErr(topLevelHelp());
            return CommandException.EXIT_USAGE;
        }

        List<String> groupArgs = args.subList(1, args.size());
        if (help || groupArgs.isEmpty() || groupArgs.get(0).equals("help")) {
            out.print(group.help());
            return help || !groupArgs.isEmpty() ? 0 : CommandException.EXIT_USAGE;
        }

        try {
            group.run(ctx, new ArrayList<>(groupArgs));
            return 0;
        } catch (CommandException e) {
            if (e.exitCode != CommandException.EXIT_INTERRUPTED) {
                out.printlnErr(DeviceApi.CLI_NAME + " " + group.name() + ": " + e.getMessage());
                if (e.exitCode == CommandException.EXIT_USAGE)
                    out.printlnErr("Run \"" + DeviceApi.CLI_NAME + " " + group.name() + " help\" for usage.");
            }
            return e.exitCode;
        } catch (SecurityException e) {
            out.printlnErr(DeviceApi.CLI_NAME + " " + group.name() + ": permission denied: " + e.getMessage());
            out.printlnErr("Run \"" + DeviceApi.CLI_NAME + " perm request\" to grant the permissions device commands need.");
            return CommandException.EXIT_PERMISSION;
        } catch (RuntimeException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Command failed: " + Arrays.toString(rawArgs.toArray()), e);
            out.printlnErr(DeviceApi.CLI_NAME + " " + group.name() + ": internal error: " + e);
            return CommandException.EXIT_FAILURE;
        }
    }

    private CommandGroup findGroup(@NonNull String name) {
        String resolved = mAliases.containsKey(name) ? mAliases.get(name) : name;
        return mGroups.get(resolved);
    }

    @NonNull
    String topLevelHelp() {
        StringBuilder sb = new StringBuilder();
        sb.append("Usage: ").append(DeviceApi.CLI_NAME).append(" <command> [args] [--json]\n\n");
        sb.append("Control Bluetooth, BLE, Wi-Fi and networking of this device from the terminal.\n\n");
        sb.append("Commands:\n");
        for (CommandGroup group : mGroups.values())
            sb.append("  ").append(TextFormat.pad(group.name(), 9)).append(group.summary()).append('\n');
        sb.append("  ").append(TextFormat.pad("version", 9)).append("Show app and protocol version\n");
        sb.append("  ").append(TextFormat.pad("help", 9)).append("Show help, or \"help <command>\" for a command\n\n");
        sb.append("Global options:\n");
        sb.append("  --json   Print machine readable JSON (JSON lines for streaming commands)\n");
        sb.append("  --help   Show help for a command\n\n");
        sb.append("Examples:\n");
        sb.append("  ").append(DeviceApi.CLI_NAME).append(" ble scan --duration 5\n");
        sb.append("  ").append(DeviceApi.CLI_NAME).append(" ble read AA:BB:CC:DD:EE:FF 2a19\n");
        sb.append("  ").append(DeviceApi.CLI_NAME).append(" wifi scan --json | jq '.[0]'\n");
        sb.append("  ").append(DeviceApi.CLI_NAME).append(" net info\n");
        return sb.toString();
    }

}
