package com.termux.app.device.bluetooth;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.os.Build;
import android.os.ParcelUuid;
import android.util.SparseArray;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.app.device.Bytes;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Decodes BLE advertisements into maps for command output, including iBeacon and Eddystone frames. */
public final class BleAdvertisement {

    private static final int COMPANY_APPLE = 0x004C;
    private static final UUID EDDYSTONE_SERVICE = BleUuids.fromShort(0xFEAA);

    private static final Map<Integer, String> COMPANIES = new HashMap<>();

    static {
        COMPANIES.put(0x0006, "Microsoft");
        COMPANIES.put(0x000F, "Broadcom");
        COMPANIES.put(0x004C, "Apple");
        COMPANIES.put(0x0059, "Nordic Semiconductor");
        COMPANIES.put(0x0075, "Samsung");
        COMPANIES.put(0x0087, "Garmin");
        COMPANIES.put(0x00E0, "Google");
        COMPANIES.put(0x0157, "Huami");
        COMPANIES.put(0x0171, "Amazon");
        COMPANIES.put(0x0224, "Fitbit");
        COMPANIES.put(0x027D, "Huawei");
        COMPANIES.put(0x02E5, "Espressif");
        COMPANIES.put(0x038F, "Xiaomi");
        COMPANIES.put(0x0499, "Ruuvi Innovations");
        COMPANIES.put(0x05A7, "Sonos");
    }

    private BleAdvertisement() {}

    @Nullable
    public static String companyName(int companyId) {
        return COMPANIES.get(companyId);
    }

    @Nullable
    public static String deviceName(@NonNull ScanResult result) {
        ScanRecord record = result.getScanRecord();
        String name = record != null ? record.getDeviceName() : null;
        if (name == null || name.isEmpty()) {
            try {
                name = result.getDevice().getName();
            } catch (SecurityException e) {
                name = null;
            }
        }
        return name == null || name.isEmpty() ? null : name;
    }

    /** Decode a scan result for {@code --json} output. */
    @NonNull
    public static Map<String, Object> toMap(@NonNull ScanResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        BluetoothDevice device = result.getDevice();
        map.put("address", device.getAddress());
        map.put("name", deviceName(result));
        map.put("rssi", result.getRssi());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            map.put("connectable", result.isConnectable());
            if (result.getTxPower() != ScanResult.TX_POWER_NOT_PRESENT) map.put("tx_power", result.getTxPower());
        }
        try {
            map.put("bonded", device.getBondState() == BluetoothDevice.BOND_BONDED);
        } catch (SecurityException e) {
            // Unknown without connect permission.
        }

        ScanRecord record = result.getScanRecord();
        if (record != null) {
            if (record.getTxPowerLevel() != Integer.MIN_VALUE) map.put("tx_power_level", record.getTxPowerLevel());

            List<String> services = new ArrayList<>();
            if (record.getServiceUuids() != null)
                for (ParcelUuid uuid : record.getServiceUuids()) services.add(BleUuids.describe(uuid.getUuid()));
            map.put("services", services);

            List<Map<String, Object>> manufacturerData = new ArrayList<>();
            SparseArray<byte[]> data = record.getManufacturerSpecificData();
            if (data != null) {
                for (int i = 0; i < data.size(); i++) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("company_id", String.format(Locale.ROOT, "0x%04x", data.keyAt(i)));
                    entry.put("company", companyName(data.keyAt(i)));
                    entry.put("data", Bytes.toHex(data.valueAt(i)));
                    manufacturerData.add(entry);
                }
            }
            map.put("manufacturer_data", manufacturerData);

            List<Map<String, Object>> serviceData = new ArrayList<>();
            if (record.getServiceData() != null) {
                for (Map.Entry<ParcelUuid, byte[]> entry : record.getServiceData().entrySet()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("uuid", BleUuids.describe(entry.getKey().getUuid()));
                    item.put("data", Bytes.toHex(entry.getValue()));
                    serviceData.add(item);
                }
            }
            map.put("service_data", serviceData);

            Map<String, Object> beacon = decodeBeacon(record);
            if (beacon != null) map.put("beacon", beacon);
            map.put("raw", Bytes.toHex(record.getBytes()));
        }
        return map;
    }

    /** One line summary of a scan result for text output. */
    @NonNull
    public static String toLine(@NonNull ScanResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append(result.getDevice().getAddress());
        sb.append(String.format(Locale.ROOT, "  %4d dBm  ", result.getRssi()));
        String name = deviceName(result);
        sb.append(name != null ? name : "(unnamed)");
        String summary = summary(result);
        if (!summary.isEmpty()) sb.append("  ").append(summary);
        return sb.toString();
    }

    /** Beacon, advertised services and manufacturer of a scan result, like {@code [iBeacon ...]  services: 180f}. */
    @NonNull
    public static String summary(@NonNull ScanResult result) {
        StringBuilder sb = new StringBuilder();
        ScanRecord record = result.getScanRecord();
        if (record == null) return "";
        Map<String, Object> beacon = decodeBeacon(record);
        if (beacon != null) {
            sb.append('[').append(beacon.get("type"));
            if (beacon.containsKey("url")) sb.append(' ').append(beacon.get("url"));
            if (beacon.containsKey("major"))
                sb.append(" major=").append(beacon.get("major")).append(" minor=").append(beacon.get("minor"));
            sb.append(']');
        }
        if (record.getServiceUuids() != null && !record.getServiceUuids().isEmpty()) {
            if (sb.length() > 0) sb.append("  ");
            sb.append("services:");
            for (ParcelUuid uuid : record.getServiceUuids()) sb.append(' ').append(BleUuids.format(uuid.getUuid()));
        }
        SparseArray<byte[]> data = record.getManufacturerSpecificData();
        if (data != null && data.size() > 0) {
            if (sb.length() > 0) sb.append("  ");
            String company = companyName(data.keyAt(0));
            sb.append("mfr: ").append(company != null ? company : String.format(Locale.ROOT, "0x%04x", data.keyAt(0)));
        }
        return sb.toString();
    }

    /** Decode iBeacon and Eddystone UID/URL frames. */
    @Nullable
    static Map<String, Object> decodeBeacon(@NonNull ScanRecord record) {
        byte[] apple = record.getManufacturerSpecificData(COMPANY_APPLE);
        if (apple != null && apple.length >= 23 && apple[0] == 0x02 && apple[1] == 0x15) {
            Map<String, Object> beacon = new LinkedHashMap<>();
            beacon.put("type", "iBeacon");
            String hex = Bytes.toHex(java.util.Arrays.copyOfRange(apple, 2, 18));
            beacon.put("uuid", hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-" +
                hex.substring(16, 20) + "-" + hex.substring(20));
            beacon.put("major", ((apple[18] & 0xFF) << 8) | (apple[19] & 0xFF));
            beacon.put("minor", ((apple[20] & 0xFF) << 8) | (apple[21] & 0xFF));
            beacon.put("measured_power", (int) apple[22]);
            return beacon;
        }

        byte[] eddystone = record.getServiceData(new ParcelUuid(EDDYSTONE_SERVICE));
        if (eddystone != null && eddystone.length >= 2) {
            Map<String, Object> beacon = new LinkedHashMap<>();
            int frameType = eddystone[0] & 0xFF;
            if (frameType == 0x00 && eddystone.length >= 18) {
                beacon.put("type", "Eddystone-UID");
                beacon.put("namespace", Bytes.toHex(java.util.Arrays.copyOfRange(eddystone, 2, 12)));
                beacon.put("instance", Bytes.toHex(java.util.Arrays.copyOfRange(eddystone, 12, 18)));
                return beacon;
            } else if (frameType == 0x10 && eddystone.length >= 3) {
                String url = decodeEddystoneUrl(eddystone);
                if (url != null) {
                    beacon.put("type", "Eddystone-URL");
                    beacon.put("url", url);
                    return beacon;
                }
            } else if (frameType == 0x20) {
                beacon.put("type", "Eddystone-TLM");
                return beacon;
            }
        }
        return null;
    }

    private static final String[] EDDYSTONE_URL_SCHEMES = {"http://www.", "https://www.", "http://", "https://"};
    private static final String[] EDDYSTONE_URL_EXPANSIONS = {".com/", ".org/", ".edu/", ".net/", ".info/", ".biz/",
        ".gov/", ".com", ".org", ".edu", ".net", ".info", ".biz", ".gov"};

    @Nullable
    static String decodeEddystoneUrl(@NonNull byte[] frame) {
        int scheme = frame[2] & 0xFF;
        if (scheme >= EDDYSTONE_URL_SCHEMES.length) return null;
        StringBuilder url = new StringBuilder(EDDYSTONE_URL_SCHEMES[scheme]);
        for (int i = 3; i < frame.length; i++) {
            int b = frame[i] & 0xFF;
            if (b < EDDYSTONE_URL_EXPANSIONS.length) url.append(EDDYSTONE_URL_EXPANSIONS[b]);
            else if (b > 0x20 && b < 0x7F) url.append(new String(new byte[]{(byte) b}, StandardCharsets.US_ASCII));
            else return null;
        }
        return url.toString();
    }

}
