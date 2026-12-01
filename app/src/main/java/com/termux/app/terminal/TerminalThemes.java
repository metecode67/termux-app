package com.termux.app.terminal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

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
import java.util.Collections;
import java.util.List;

/**
 * Built-in terminal color themes, applied by writing {@code ~/.termux/colors.properties}, the same
 * file the Termux:Styling plugin writes, so no plugin is needed to change colors.
 */
public final class TerminalThemes {

    private static final String LOG_TAG = "TerminalThemes";

    /** First line of colors files written by the theme picker, used to recognize them. */
    static final String MARKER = "# Theme: ";

    public static final class Theme {
        @NonNull public final String name;
        @NonNull public final String background;
        @NonNull public final String foreground;
        @NonNull public final String cursor;
        /** The 16 ANSI colors, color0 to color15. */
        @NonNull public final String[] colors;

        Theme(@NonNull String name, @NonNull String background, @NonNull String foreground, @NonNull String cursor,
              @NonNull String... colors) {
            if (colors.length != 16) throw new IllegalArgumentException("Theme " + name + " needs 16 colors");
            this.name = name;
            this.background = background;
            this.foreground = foreground;
            this.cursor = cursor;
            this.colors = colors;
        }

        @NonNull
        String toProperties() {
            StringBuilder sb = new StringBuilder();
            sb.append(MARKER).append(name).append('\n');
            sb.append("# Written by the color theme picker. Edit freely, or pick \"Default\" to remove.\n");
            sb.append("background=").append(background).append('\n');
            sb.append("foreground=").append(foreground).append('\n');
            sb.append("cursor=").append(cursor).append('\n');
            for (int i = 0; i < colors.length; i++) sb.append("color").append(i).append('=').append(colors[i]).append('\n');
            return sb.toString();
        }
    }

    /** Name of the entry that restores the default colors. */
    public static final String DEFAULT_THEME_NAME = "Default";

    private static final List<Theme> THEMES;

    static {
        List<Theme> themes = new ArrayList<>();
        themes.add(new Theme("Nova", "#0b1020", "#e6e9f2", "#7c9cff",
            "#1b2233", "#ff6b81", "#5be49b", "#ffd166", "#7c9cff", "#c792ea", "#5ad1e6", "#c8cde0",
            "#4a5470", "#ff8fa0", "#7ff0b4", "#ffe08a", "#a3b8ff", "#dbb0f5", "#86e3f2", "#ffffff"));
        themes.add(new Theme("Dracula", "#282a36", "#f8f8f2", "#f8f8f2",
            "#21222c", "#ff5555", "#50fa7b", "#f1fa8c", "#bd93f9", "#ff79c6", "#8be9fd", "#f8f8f2",
            "#6272a4", "#ff6e6e", "#69ff94", "#ffffa5", "#d6acff", "#ff92df", "#a4ffff", "#ffffff"));
        themes.add(new Theme("Tokyo Night", "#1a1b26", "#c0caf5", "#c0caf5",
            "#15161e", "#f7768e", "#9ece6a", "#e0af68", "#7aa2f7", "#bb9af7", "#7dcfff", "#a9b1d6",
            "#414868", "#f7768e", "#9ece6a", "#e0af68", "#7aa2f7", "#bb9af7", "#7dcfff", "#c0caf5"));
        themes.add(new Theme("Catppuccin Mocha", "#1e1e2e", "#cdd6f4", "#f5e0dc",
            "#45475a", "#f38ba8", "#a6e3a1", "#f9e2af", "#89b4fa", "#f5c2e7", "#94e2d5", "#bac2de",
            "#585b70", "#f38ba8", "#a6e3a1", "#f9e2af", "#89b4fa", "#f5c2e7", "#94e2d5", "#a6adc8"));
        themes.add(new Theme("Gruvbox Dark", "#282828", "#ebdbb2", "#ebdbb2",
            "#282828", "#cc241d", "#98971a", "#d79921", "#458588", "#b16286", "#689d6a", "#a89984",
            "#928374", "#fb4934", "#b8bb26", "#fabd2f", "#83a598", "#d3869b", "#8ec07c", "#ebdbb2"));
        themes.add(new Theme("Nord", "#2e3440", "#d8dee9", "#d8dee9",
            "#3b4252", "#bf616a", "#a3be8c", "#ebcb8b", "#81a1c1", "#b48ead", "#88c0d0", "#e5e9f0",
            "#4c566a", "#bf616a", "#a3be8c", "#ebcb8b", "#81a1c1", "#b48ead", "#8fbcbb", "#eceff4"));
        themes.add(new Theme("One Dark", "#282c34", "#abb2bf", "#528bff",
            "#282c34", "#e06c75", "#98c379", "#e5c07b", "#61afef", "#c678dd", "#56b6c2", "#abb2bf",
            "#5c6370", "#e06c75", "#98c379", "#e5c07b", "#61afef", "#c678dd", "#56b6c2", "#ffffff"));
        themes.add(new Theme("Monokai", "#272822", "#f8f8f2", "#f8f8f0",
            "#272822", "#f92672", "#a6e22e", "#f4bf75", "#66d9ef", "#ae81ff", "#a1efe4", "#f8f8f2",
            "#75715e", "#f92672", "#a6e22e", "#f4bf75", "#66d9ef", "#ae81ff", "#a1efe4", "#f9f8f5"));
        themes.add(new Theme("Solarized Dark", "#002b36", "#839496", "#93a1a1",
            "#073642", "#dc322f", "#859900", "#b58900", "#268bd2", "#d33682", "#2aa198", "#eee8d5",
            "#002b36", "#cb4b16", "#586e75", "#657b83", "#839496", "#6c71c4", "#93a1a1", "#fdf6e3"));
        themes.add(new Theme("Solarized Light", "#fdf6e3", "#657b83", "#586e75",
            "#073642", "#dc322f", "#859900", "#b58900", "#268bd2", "#d33682", "#2aa198", "#eee8d5",
            "#002b36", "#cb4b16", "#586e75", "#657b83", "#839496", "#6c71c4", "#93a1a1", "#fdf6e3"));
        THEMES = Collections.unmodifiableList(themes);
    }

    private TerminalThemes() {}

    @NonNull
    public static List<Theme> getThemes() {
        return THEMES;
    }

    /** Names for the picker, starting with {@link #DEFAULT_THEME_NAME}. */
    @NonNull
    public static String[] getThemeNames() {
        String[] names = new String[THEMES.size() + 1];
        names[0] = DEFAULT_THEME_NAME;
        for (int i = 0; i < THEMES.size(); i++) names[i + 1] = THEMES.get(i).name;
        return names;
    }

    /** @return The name of the theme in the colors file, {@link #DEFAULT_THEME_NAME} if none, or null if custom. */
    @Nullable
    public static String getCurrentThemeName() {
        File file = TermuxConstants.TERMUX_COLOR_PROPERTIES_FILE;
        if (!file.isFile()) return DEFAULT_THEME_NAME;
        String firstLine = readFirstLine(file);
        if (firstLine != null && firstLine.startsWith(MARKER)) return firstLine.substring(MARKER.length()).trim();
        return null;
    }

    /**
     * Apply a theme by name. A colors file not written by the picker is backed up to
     * {@code colors.properties.bak} first, so hand made color schemes are never lost.
     *
     * @return {@code true} on success.
     */
    public static boolean apply(@NonNull String name) {
        File file = TermuxConstants.TERMUX_COLOR_PROPERTIES_FILE;
        try {
            backupCustomColors(file);
            if (DEFAULT_THEME_NAME.equals(name)) {
                return !file.exists() || file.delete();
            }
            Theme theme = null;
            for (Theme candidate : THEMES) if (candidate.name.equals(name)) theme = candidate;
            if (theme == null) return false;

            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
                writer.write(theme.toProperties());
            }
            return true;
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to apply theme " + name, e);
            return false;
        }
    }

    private static void backupCustomColors(@NonNull File file) throws IOException {
        if (!file.isFile()) return;
        String firstLine = readFirstLine(file);
        if (firstLine != null && firstLine.startsWith(MARKER)) return;
        File backup = new File(file.getPath() + ".bak");
        if (backup.exists()) return;
        try (FileInputStream in = new FileInputStream(file); FileOutputStream out = new FileOutputStream(backup)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
        Logger.logInfo(LOG_TAG, "Backed up custom colors to " + backup);
    }

    @Nullable
    private static String readFirstLine(@NonNull File file) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            return reader.readLine();
        } catch (IOException e) {
            return null;
        }
    }

}
