package com.termux.app.device;

import androidx.annotation.NonNull;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Renders command results as aligned, human readable text. */
public final class TextFormat {

    private TextFormat() {}

    /**
     * Render a map as aligned {@code key  value} lines. Nested maps are indented below their key,
     * lists of scalars are comma separated and lists of maps are rendered as indented blocks.
     */
    @NonNull
    public static String keyValues(@NonNull Map<String, ?> map) {
        StringBuilder sb = new StringBuilder();
        appendKeyValues(sb, map, 0);
        return sb.toString();
    }

    private static void appendKeyValues(StringBuilder sb, Map<String, ?> map, int depth) {
        int keyWidth = 0;
        for (String key : map.keySet()) keyWidth = Math.max(keyWidth, humanize(key).length());

        for (Map.Entry<String, ?> entry : map.entrySet()) {
            Object value = entry.getValue();
            indent(sb, depth);
            String key = humanize(entry.getKey());
            if (value instanceof Map) {
                sb.append(key).append(":\n");
                //noinspection unchecked
                appendKeyValues(sb, (Map<String, ?>) value, depth + 1);
            } else if (value instanceof Collection && containsMaps((Collection<?>) value)) {
                sb.append(key).append(":\n");
                int index = 0;
                for (Object item : (Collection<?>) value) {
                    if (index++ > 0) sb.append('\n');
                    if (item instanceof Map) {
                        //noinspection unchecked
                        appendKeyValues(sb, (Map<String, ?>) item, depth + 1);
                    } else {
                        indent(sb, depth + 1);
                        sb.append(scalar(item)).append('\n');
                    }
                }
            } else {
                sb.append(pad(key, keyWidth)).append("  ").append(scalar(value)).append('\n');
            }
        }
    }

    /**
     * Render rows as a table with a header.
     *
     * @param rows The rows to render.
     * @param keys The keys of the row maps to show as columns.
     * @param headers The column headers, same size as {@code keys}.
     */
    @NonNull
    public static String table(@NonNull List<? extends Map<String, ?>> rows, @NonNull String[] keys, @NonNull String[] headers) {
        int[] widths = new int[keys.length];
        for (int c = 0; c < keys.length; c++) widths[c] = headers[c].length();
        for (Map<String, ?> row : rows)
            for (int c = 0; c < keys.length; c++)
                widths[c] = Math.max(widths[c], scalar(row.get(keys[c])).length());

        StringBuilder sb = new StringBuilder();
        for (int c = 0; c < keys.length; c++) {
            sb.append(c == keys.length - 1 ? headers[c] : pad(headers[c], widths[c] + 2));
        }
        sb.append('\n');
        for (Map<String, ?> row : rows) {
            for (int c = 0; c < keys.length; c++) {
                String cell = scalar(row.get(keys[c]));
                sb.append(c == keys.length - 1 ? cell : pad(cell, widths[c] + 2));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    @NonNull
    public static String scalar(Object value) {
        if (value == null) return "-";
        if (value instanceof Collection) {
            Collection<?> collection = (Collection<?>) value;
            if (collection.isEmpty()) return "-";
            StringBuilder sb = new StringBuilder();
            for (Object item : collection) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(scalar(item));
            }
            return sb.toString();
        }
        if (value instanceof Map) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (entry.getValue() == null) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(entry.getKey()).append(' ').append(scalar(entry.getValue()));
            }
            return sb.length() == 0 ? "-" : sb.toString();
        }
        if (value instanceof Boolean) return ((Boolean) value) ? "yes" : "no";
        String s = value.toString();
        return s.isEmpty() ? "-" : s;
    }

    /** Turn {@code snake_case} keys into readable labels, like {@code link_speed} to {@code Link speed}. */
    @NonNull
    public static String humanize(@NonNull String key) {
        String s = key.replace('_', ' ');
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @NonNull
    public static String pad(@NonNull String s, int width) {
        if (s.length() >= width) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < width) sb.append(' ');
        return sb.toString();
    }

    private static boolean containsMaps(Collection<?> collection) {
        for (Object item : collection) if (item instanceof Map) return true;
        return false;
    }

    private static void indent(StringBuilder sb, int depth) {
        for (int i = 0; i < depth; i++) sb.append("  ");
    }

}
