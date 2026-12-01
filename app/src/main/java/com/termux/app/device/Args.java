package com.termux.app.device;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parsed command arguments: positionals, {@code --key value} / {@code --key=value} options and
 * boolean {@code --flag}s. Options must be declared as taking a value, so that {@code --json}
 * followed by a positional is not mistaken for an option value. Short aliases like {@code -d}
 * can be mapped to long names.
 */
public final class Args {

    @NonNull private final List<String> mPositionals = new ArrayList<>();
    @NonNull private final Map<String, String> mOptions = new HashMap<>();
    @NonNull private final Set<String> mFlags = new HashSet<>();

    private Args() {}

    /**
     * Parse arguments.
     *
     * @param args The raw arguments.
     * @param valueOptions Long option names (without {@code --}) that take a value.
     * @param aliases Short option to long option name mapping, like {@code "d" -> "duration"}.
     */
    @NonNull
    public static Args parse(@NonNull List<String> args, @NonNull Set<String> valueOptions,
                             @NonNull Map<String, String> aliases) throws CommandException {
        Args parsed = new Args();
        boolean onlyPositionals = false;
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (onlyPositionals || arg.equals("-") || !arg.startsWith("-")) {
                parsed.mPositionals.add(arg);
                continue;
            }
            if (arg.equals("--")) {
                onlyPositionals = true;
                continue;
            }

            String name;
            String value = null;
            if (arg.startsWith("--")) {
                name = arg.substring(2);
                int equals = name.indexOf('=');
                if (equals >= 0) {
                    value = name.substring(equals + 1);
                    name = name.substring(0, equals);
                }
            } else {
                String alias = arg.substring(1);
                name = aliases.get(alias);
                if (name == null) {
                    // Allow negative numbers as positionals, like a minimum RSSI of -70.
                    if (isNumber(arg)) {
                        parsed.mPositionals.add(arg);
                        continue;
                    }
                    throw CommandException.usage("Unknown option \"" + arg + "\"");
                }
            }

            if (valueOptions.contains(name)) {
                if (value == null) {
                    if (i + 1 >= args.size())
                        throw CommandException.usage("Option \"--" + name + "\" requires a value");
                    value = args.get(++i);
                }
                parsed.mOptions.put(name, value);
            } else {
                if (value != null)
                    throw CommandException.usage("Option \"--" + name + "\" does not take a value");
                parsed.mFlags.add(name);
            }
        }
        return parsed;
    }

    @NonNull
    public static Set<String> names(String... names) {
        return new HashSet<>(Arrays.asList(names));
    }

    @NonNull
    public static Map<String, String> aliases(String... pairs) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return map;
    }

    @NonNull
    public List<String> positionals() {
        return Collections.unmodifiableList(mPositionals);
    }

    @Nullable
    public String positional(int index) {
        return index < mPositionals.size() ? mPositionals.get(index) : null;
    }

    @NonNull
    public String requirePositional(int index, @NonNull String name) throws CommandException {
        String value = positional(index);
        if (value == null || value.isEmpty())
            throw CommandException.usage("Missing argument <" + name + ">");
        return value;
    }

    public boolean flag(@NonNull String name) {
        return mFlags.contains(name);
    }

    @Nullable
    public String option(@NonNull String name) {
        return mOptions.get(name);
    }

    @NonNull
    public String option(@NonNull String name, @NonNull String defaultValue) {
        String value = mOptions.get(name);
        return value != null ? value : defaultValue;
    }

    public int intOption(@NonNull String name, int defaultValue, int min, int max) throws CommandException {
        String value = mOptions.get(name);
        if (value == null) return defaultValue;
        int parsed;
        try {
            parsed = Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw CommandException.usage("Option \"--" + name + "\" must be a number, got \"" + value + "\"");
        }
        if (parsed < min || parsed > max)
            throw CommandException.usage("Option \"--" + name + "\" must be between " + min + " and " + max);
        return parsed;
    }

    /** Parse a duration in seconds, which may be fractional like {@code 2.5}. Returns millis. */
    public long durationMillisOption(@NonNull String name, long defaultMillis, long maxMillis) throws CommandException {
        String value = mOptions.get(name);
        if (value == null) return defaultMillis;
        double seconds;
        try {
            seconds = Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            throw CommandException.usage("Option \"--" + name + "\" must be a number of seconds, got \"" + value + "\"");
        }
        if (seconds < 0 || seconds * 1000 > maxMillis)
            throw CommandException.usage("Option \"--" + name + "\" must be between 0 and " + (maxMillis / 1000) + " seconds");
        return (long) (seconds * 1000);
    }

    private static boolean isNumber(String s) {
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

}
