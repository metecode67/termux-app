package com.termux.app.terminal;

import androidx.annotation.NonNull;

import com.termux.app.device.DeviceApi;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Saved command snippets, shown in the drawer for quick insertion into the terminal. Stored in
 * {@code ~/.termux/snippets} as one snippet per line, either {@code Label: command} or just
 * {@code command}, so they can also be edited with any text editor.
 */
public final class CommandSnippets {

    private static final String LOG_TAG = "CommandSnippets";

    public static final File FILE = new File(TermuxConstants.TERMUX_DATA_HOME_DIR_PATH, "snippets");

    private static final String HEADER =
        "# Command snippets, shown in the drawer. One per line, either \"Label: command\" or just \"command\".\n" +
        "# Lines starting with # are ignored.\n";

    private static final String DEFAULTS =
        "Update packages: pkg update && pkg upgrade\n" +
        "Allow storage access: termux-setup-storage\n" +
        "Scan BLE devices: " + DeviceApi.CLI_NAME + " ble scan -d 5\n" +
        "Wi-Fi networks: " + DeviceApi.CLI_NAME + " wifi scan --unique\n" +
        "Network info: " + DeviceApi.CLI_NAME + " net info\n" +
        "Device commands help: " + DeviceApi.CLI_NAME + " help\n" +
        "Disk usage: du -sh ~/* 2>/dev/null | sort -h\n";

    public static final class Snippet {
        @NonNull public final String label;
        @NonNull public final String command;

        Snippet(@NonNull String label, @NonNull String command) {
            this.label = label;
            this.command = command;
        }

        @NonNull
        String toLine() {
            return label.equals(command) ? command : label + ": " + command;
        }
    }

    private CommandSnippets() {}

    /** Parse one line, or return null for comments and blank lines. */
    static Snippet parseLine(@NonNull String line) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return null;
        int separator = trimmed.indexOf(": ");
        // Only treat it as a label if it looks like one, so commands containing ": " still work.
        if (separator > 0 && separator <= 40 && !trimmed.substring(0, separator).matches(".*[|;&$`'\"<>].*")) {
            String command = trimmed.substring(separator + 2).trim();
            if (!command.isEmpty()) return new Snippet(trimmed.substring(0, separator).trim(), command);
        }
        return new Snippet(trimmed, trimmed);
    }

    /** Load snippets, creating the file with useful defaults on first use. */
    @NonNull
    public static List<Snippet> load() {
        if (!FILE.exists()) writeRaw(HEADER + DEFAULTS);
        List<Snippet> snippets = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(FILE), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                Snippet snippet = parseLine(line);
                if (snippet != null) snippets.add(snippet);
            }
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to read snippets", e);
        }
        return snippets;
    }

    public static boolean add(@NonNull String label, @NonNull String command) {
        List<Snippet> snippets = load();
        String cleanCommand = command.replace('\n', ' ').trim();
        String cleanLabel = label.replace('\n', ' ').replace(": ", " ").trim();
        if (cleanCommand.isEmpty()) return false;
        snippets.add(new Snippet(cleanLabel.isEmpty() ? cleanCommand : cleanLabel, cleanCommand));
        return save(snippets);
    }

    public static boolean remove(int index) {
        List<Snippet> snippets = load();
        if (index < 0 || index >= snippets.size()) return false;
        snippets.remove(index);
        return save(snippets);
    }

    private static boolean save(@NonNull List<Snippet> snippets) {
        StringBuilder sb = new StringBuilder(HEADER);
        for (Snippet snippet : snippets) sb.append(snippet.toLine()).append('\n');
        return writeRaw(sb.toString());
    }

    private static boolean writeRaw(@NonNull String content) {
        File parent = FILE.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(FILE), StandardCharsets.UTF_8)) {
            writer.write(content);
            return true;
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to write snippets", e);
            return false;
        }
    }

}
