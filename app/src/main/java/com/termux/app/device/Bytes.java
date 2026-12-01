package com.termux.app.device;

import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

/** Conversions between byte values and their text forms for device commands. */
public final class Bytes {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private Bytes() {}

    @NonNull
    public static String toHex(@Nullable byte[] bytes) {
        if (bytes == null) return "";
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            chars[i * 2] = HEX[(bytes[i] >> 4) & 0xF];
            chars[i * 2 + 1] = HEX[bytes[i] & 0xF];
        }
        return new String(chars);
    }

    /**
     * Parse hex like {@code 01ff}, {@code 0x01ff}, {@code 01:ff} or {@code "01 ff"}.
     *
     * @throws IllegalArgumentException if the value is not valid hex.
     */
    @NonNull
    public static byte[] fromHex(@NonNull String value) {
        String s = value.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        s = s.replace(":", "").replace(" ", "").replace("-", "");
        if (s.length() % 2 != 0)
            throw new IllegalArgumentException("Hex value \"" + value + "\" must have an even number of digits");
        byte[] bytes = new byte[s.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            int high = Character.digit(s.charAt(i * 2), 16);
            int low = Character.digit(s.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0)
                throw new IllegalArgumentException("Invalid hex value \"" + value + "\"");
            bytes[i] = (byte) ((high << 4) | low);
        }
        return bytes;
    }

    @NonNull
    public static String toBase64(@NonNull byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    @NonNull
    public static byte[] fromBase64(@NonNull String value) {
        return Base64.decode(value.trim(), Base64.DEFAULT);
    }

    /** @return The bytes as text if they are valid UTF-8 without control characters, otherwise null. */
    @Nullable
    public static String toPrintableText(@NonNull byte[] bytes) {
        if (bytes.length == 0) return null;
        // Strip trailing NULs common in fixed size string characteristics.
        int length = bytes.length;
        while (length > 0 && bytes[length - 1] == 0) length--;
        if (length == 0) return null;
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, length)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') return null;
            if (c == 0x7F) return null;
        }
        return text;
    }

    /** Unsigned little endian integer value of up to 4 bytes, the common encoding of GATT values. */
    @Nullable
    public static Long toUnsignedLittleEndian(@NonNull byte[] bytes) {
        if (bytes.length == 0 || bytes.length > 4) return null;
        long value = 0;
        for (int i = bytes.length - 1; i >= 0; i--) value = (value << 8) | (bytes[i] & 0xFF);
        return value;
    }

    /** Describe a value in all useful forms, for command output. */
    @NonNull
    public static Map<String, Object> describe(@NonNull byte[] bytes) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("hex", toHex(bytes));
        String text = toPrintableText(bytes);
        if (text != null) map.put("text", text);
        Long number = toUnsignedLittleEndian(bytes);
        if (number != null) map.put("uint_le", number);
        map.put("length", bytes.length);
        return map;
    }

    /** One line description of a value, like {@code 64 "d" (100)}. */
    @NonNull
    public static String describeLine(@NonNull byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length == 0 ? "(empty)" : toHex(bytes));
        String text = toPrintableText(bytes);
        if (text != null) sb.append("  \"").append(text.replace("\n", "\\n")).append('"');
        Long number = toUnsignedLittleEndian(bytes);
        if (number != null) sb.append("  (").append(number).append(')');
        return sb.toString();
    }

}
