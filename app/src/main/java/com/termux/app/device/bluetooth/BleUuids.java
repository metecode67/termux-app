package com.termux.app.device.bluetooth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Parsing, formatting and names of Bluetooth SIG assigned UUIDs. */
public final class BleUuids {

    /** The Bluetooth base UUID 0000xxxx-0000-1000-8000-00805f9b34fb. */
    private static final long BASE_UUID_LSB = 0x800000805F9B34FBL;
    private static final long BASE_UUID_MSB_LOWER = 0x0000_1000L;

    /** Client Characteristic Configuration Descriptor, used to enable notifications. */
    public static final UUID CCCD = fromShort(0x2902);

    private static final Pattern HEX_16_OR_32 = Pattern.compile("(0x)?[0-9a-fA-F]{4}([0-9a-fA-F]{4})?");

    private static final Map<Integer, String> NAMES = new HashMap<>();

    static {
        // Services
        NAMES.put(0x1800, "Generic Access");
        NAMES.put(0x1801, "Generic Attribute");
        NAMES.put(0x1802, "Immediate Alert");
        NAMES.put(0x1803, "Link Loss");
        NAMES.put(0x1804, "Tx Power");
        NAMES.put(0x1805, "Current Time");
        NAMES.put(0x180A, "Device Information");
        NAMES.put(0x180D, "Heart Rate");
        NAMES.put(0x180F, "Battery");
        NAMES.put(0x1810, "Blood Pressure");
        NAMES.put(0x1812, "Human Interface Device");
        NAMES.put(0x1816, "Cycling Speed and Cadence");
        NAMES.put(0x1818, "Cycling Power");
        NAMES.put(0x1819, "Location and Navigation");
        NAMES.put(0x181A, "Environmental Sensing");
        NAMES.put(0x181C, "User Data");
        NAMES.put(0x181D, "Weight Scale");
        NAMES.put(0x1826, "Fitness Machine");
        NAMES.put(0xFE59, "Nordic DFU");
        NAMES.put(0xFEAA, "Eddystone");
        // Characteristics
        NAMES.put(0x2A00, "Device Name");
        NAMES.put(0x2A01, "Appearance");
        NAMES.put(0x2A04, "Peripheral Preferred Connection Parameters");
        NAMES.put(0x2A05, "Service Changed");
        NAMES.put(0x2A06, "Alert Level");
        NAMES.put(0x2A07, "Tx Power Level");
        NAMES.put(0x2A19, "Battery Level");
        NAMES.put(0x2A23, "System ID");
        NAMES.put(0x2A24, "Model Number String");
        NAMES.put(0x2A25, "Serial Number String");
        NAMES.put(0x2A26, "Firmware Revision String");
        NAMES.put(0x2A27, "Hardware Revision String");
        NAMES.put(0x2A28, "Software Revision String");
        NAMES.put(0x2A29, "Manufacturer Name String");
        NAMES.put(0x2A2B, "Current Time");
        NAMES.put(0x2A37, "Heart Rate Measurement");
        NAMES.put(0x2A38, "Body Sensor Location");
        NAMES.put(0x2A4D, "Report");
        NAMES.put(0x2A50, "PnP ID");
        NAMES.put(0x2A6D, "Pressure");
        NAMES.put(0x2A6E, "Temperature");
        NAMES.put(0x2A6F, "Humidity");
        NAMES.put(0x2A9D, "Weight Measurement");
        NAMES.put(0x2AA6, "Central Address Resolution");
        // Descriptors
        NAMES.put(0x2900, "Characteristic Extended Properties");
        NAMES.put(0x2901, "Characteristic User Description");
        NAMES.put(0x2902, "Client Characteristic Configuration");
        NAMES.put(0x2904, "Characteristic Presentation Format");
    }

    private BleUuids() {}

    @NonNull
    public static UUID fromShort(int shortUuid) {
        return new UUID(((long) shortUuid << 32) | BASE_UUID_MSB_LOWER, BASE_UUID_LSB);
    }

    /**
     * Parse a UUID given as 16 bit ({@code 180f}, {@code 0x180F}), 32 bit ({@code 0000180f}) or full
     * 128 bit form.
     *
     * @throws IllegalArgumentException if the value is not a valid UUID.
     */
    @NonNull
    public static UUID parse(@NonNull String value) {
        String s = value.trim();
        if (HEX_16_OR_32.matcher(s).matches()) {
            if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
            return fromShort((int) Long.parseLong(s, 16));
        }
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid UUID \"" + value + "\", use a 16 bit (2a19) or 128 bit UUID");
        }
    }

    /** @return The 16/32 bit value if the UUID is based on the Bluetooth base UUID, otherwise -1. */
    public static long toShort(@NonNull UUID uuid) {
        if (uuid.getLeastSignificantBits() != BASE_UUID_LSB) return -1;
        if ((uuid.getMostSignificantBits() & 0xFFFF_FFFFL) != BASE_UUID_MSB_LOWER) return -1;
        return uuid.getMostSignificantBits() >>> 32;
    }

    /** Format a UUID in its shortest form, like {@code 180f} for SIG assigned UUIDs. */
    @NonNull
    public static String format(@NonNull UUID uuid) {
        long shortUuid = toShort(uuid);
        if (shortUuid >= 0 && shortUuid <= 0xFFFF) return String.format(Locale.ROOT, "%04x", shortUuid);
        if (shortUuid > 0xFFFF) return String.format(Locale.ROOT, "%08x", shortUuid);
        return uuid.toString();
    }

    @Nullable
    public static String name(@NonNull UUID uuid) {
        long shortUuid = toShort(uuid);
        return shortUuid >= 0 && shortUuid <= 0xFFFF ? NAMES.get((int) shortUuid) : null;
    }

    /** Format a UUID with its name if known, like {@code 2a19 (Battery Level)}. */
    @NonNull
    public static String describe(@NonNull UUID uuid) {
        String name = name(uuid);
        return name != null ? format(uuid) + " (" + name + ")" : format(uuid);
    }

}
