package com.termux.app.device.bluetooth;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.app.device.Args;
import com.termux.app.device.Bytes;
import com.termux.app.device.CommandContext;
import com.termux.app.device.CommandException;
import com.termux.app.device.CommandGroup;
import com.termux.app.device.DeviceApi;
import com.termux.app.device.DevicePermissions;
import com.termux.app.device.TextFormat;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** {@code nova ble}: Bluetooth Low Energy scanning and GATT client operations. */
@SuppressLint("MissingPermission") // Permissions are checked with DevicePermissions.ensure().
public final class BleCommands implements CommandGroup {

    private static final long DEFAULT_TIMEOUT_MS = 15_000;

    private static final Set<String> GATT_COMMANDS = new HashSet<>(java.util.Arrays.asList(
        "connect", "services", "read", "write", "notify", "subscribe", "mtu", "rssi", "priority"));

    @NonNull @Override public String name() { return "ble"; }

    @NonNull @Override public String summary() { return "Bluetooth Low Energy scan, connect, read, write and notify"; }

    @NonNull
    @Override
    public String help() {
        String cli = DeviceApi.CLI_NAME;
        return "Usage: " + cli + " ble <command> [options]\n\n" +
            "Scanning:\n" +
            "  scan                         Scan for BLE devices (default 10s)\n" +
            "      -d, --duration SECONDS   How long to scan, 0 to scan until Ctrl-C\n" +
            "      -n, --name TEXT          Only devices whose name contains TEXT\n" +
            "      --address ADDRESS        Only this device\n" +
            "      --service UUID           Only devices advertising this service\n" +
            "      --min-rssi DBM           Only devices with signal stronger than DBM, like -70\n" +
            "      --limit N                Stop after N devices\n" +
            "      --all                    Report every advertisement, not only new devices\n" +
            "      --balanced               Use less power, find devices more slowly\n\n" +
            "GATT client (ADDRESS like AA:BB:CC:DD:EE:FF, UUID like 2a19 or a full UUID):\n" +
            "  connect <ADDRESS>                     Connect and keep the connection open\n" +
            "  disconnect <ADDRESS> | --all          Close connections\n" +
            "  list                                  List open connections\n" +
            "  services <ADDRESS>                    List services and characteristics\n" +
            "  read <ADDRESS> <UUID>                 Read a characteristic\n" +
            "  write <ADDRESS> <UUID> <HEX>          Write a characteristic\n" +
            "      --text TEXT | --base64 DATA        Write text or base64 instead of hex\n" +
            "      --no-response                     Write without response\n" +
            "  notify <ADDRESS> <UUID>               Stream notifications/indications until Ctrl-C\n" +
            "      -d, --duration SECONDS | --count N\n" +
            "  mtu <ADDRESS> <SIZE>                  Request a larger MTU, like 247\n" +
            "  rssi <ADDRESS>                        Read the signal strength of a connection\n" +
            "  priority <ADDRESS> high|balanced|low  Request a connection priority\n\n" +
            "Common options:\n" +
            "  --service UUID     Service of the characteristic, if its UUID is used in several\n" +
            "  --timeout SECONDS  Timeout for connecting and each operation (default 15)\n" +
            "  --keep             Keep a connection made by this command open afterwards\n\n" +
            "Examples:\n" +
            "  " + cli + " ble scan -d 5 --min-rssi -75\n" +
            "  " + cli + " ble read AA:BB:CC:DD:EE:FF 2a19          # battery level\n" +
            "  " + cli + " ble notify AA:BB:CC:DD:EE:FF 2a37        # heart rate\n" +
            "  " + cli + " ble write AA:BB:CC:DD:EE:FF fff1 --text hello\n" +
            "  " + cli + " ble scan --json -d 3 | jq -r .address\n\n" +
            "Android allows about 5 scans per 30 seconds per app; extra scans silently find nothing.\n";
    }

    @Override
    public void run(@NonNull CommandContext ctx, @NonNull List<String> rawArgs) throws CommandException {
        String command = rawArgs.get(0);
        Args args = Args.parse(rawArgs.subList(1, rawArgs.size()),
            Args.names("duration", "name", "address", "service", "min-rssi", "limit", "timeout", "text", "base64", "count"),
            Args.aliases("d", "duration", "n", "name", "t", "timeout"));
        long timeout = args.durationMillisOption("timeout", DEFAULT_TIMEOUT_MS, 120_000);
        BluetoothAdapter adapter = BluetoothCommands.requireAdapter(ctx.context);

        switch (command) {
            case "scan":
                scan(ctx, adapter, args);
                return;
            case "list":
                list(ctx);
                return;
            case "disconnect":
                disconnect(ctx, args);
                return;
        }

        if (!GATT_COMMANDS.contains(command)) throw CommandException.usage("Unknown ble command \"" + command + "\"");

        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothConnect(ctx.context), "connecting to BLE devices");
        BluetoothCommands.requireEnabled(adapter);
        String address = GattManager.normalizeAddress(args.requirePositional(0, "address"));
        boolean existed = GattManager.get().getConnection(address) != null;
        if (!existed && !ctx.json) ctx.info("Connecting to " + address + "...");
        GattConnection connection = GattManager.get().connect(ctx.context, adapter, address, timeout, ctx::ensureConnected);
        boolean keep = existed || command.equals("connect") || args.flag("keep");

        try {
            switch (command) {
                case "connect":
                    connected(ctx, connection, existed);
                    break;
                case "services":
                    services(ctx, connection);
                    break;
                case "read":
                    read(ctx, connection, args, timeout);
                    break;
                case "write":
                    write(ctx, connection, args, timeout);
                    break;
                case "notify": case "subscribe":
                    notifications(ctx, connection, args, timeout);
                    break;
                case "mtu": {
                    int requested = parseInt(args.requirePositional(1, "size"), "size", 23, 517);
                    int mtu = connection.requestMtu(requested, timeout, ctx::ensureConnected);
                    emitValue(ctx, "mtu", mtu);
                    break;
                }
                case "rssi":
                    emitValue(ctx, "rssi", connection.readRssi(timeout, ctx::ensureConnected));
                    break;
                case "priority":
                    priority(ctx, connection, args.requirePositional(1, "priority"));
                    break;
                default:
                    throw CommandException.usage("Unknown ble command \"" + command + "\"");
            }
        } finally {
            if (!keep) GattManager.get().disconnect(address);
        }
    }

    private static int parseInt(@NonNull String value, @NonNull String name, int min, int max) throws CommandException {
        try {
            int parsed = Integer.parseInt(value.trim());
            if (parsed < min || parsed > max) throw CommandException.usage("<" + name + "> must be between " + min + " and " + max);
            return parsed;
        } catch (NumberFormatException e) {
            throw CommandException.usage("<" + name + "> must be a number, got \"" + value + "\"");
        }
    }

    private static void emitValue(@NonNull CommandContext ctx, @NonNull String key, Object value) {
        if (ctx.json) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put(key, value);
            ctx.emit(map);
        } else {
            ctx.out.println(String.valueOf(value));
        }
    }

    private void scan(@NonNull CommandContext ctx, @NonNull BluetoothAdapter adapter, @NonNull Args args) throws CommandException {
        long duration = args.durationMillisOption("duration", 10_000, 3_600_000);
        String nameFilter = args.option("name");
        String addressFilter = args.option("address") != null ? GattManager.normalizeAddress(args.option("address")) : null;
        int minRssi = args.intOption("min-rssi", -127, -127, 20);
        int limit = args.intOption("limit", 0, 0, 100_000);
        boolean all = args.flag("all");

        List<ScanFilter> filters = new ArrayList<>();
        if (addressFilter != null || args.option("service") != null) {
            ScanFilter.Builder builder = new ScanFilter.Builder();
            if (addressFilter != null) builder.setDeviceAddress(addressFilter);
            if (args.option("service") != null) builder.setServiceUuid(new ParcelUuid(parseUuid(args.option("service"))));
            filters.add(builder.build());
        }

        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothScan(ctx.context), "BLE scanning");
        BluetoothCommands.requireEnabled(adapter);
        if (!DevicePermissions.isLocationEnabled(ctx.context))
            ctx.info("Warning: location services are off, Android may not report any devices.");

        BleScanner scanner = BleScanner.create(adapter);
        if (scanner == null) throw CommandException.unavailable("BLE scanner is not available, is Bluetooth on?");

        LinkedBlockingQueue<Object> events = new LinkedBlockingQueue<>();
        // Start on the main thread so results are delivered there instead of on binder threads.
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                scanner.start(filters.isEmpty() ? null : filters, !args.flag("balanced"), new BleScanner.Listener() {
                    @Override public void onResult(@NonNull ScanResult result) { events.add(result); }
                    @Override public void onFailed(@NonNull String message) { events.add(message); }
                });
            } catch (RuntimeException e) {
                events.add("could not start scan: " + e.getMessage());
            }
        });

        if (!ctx.json)
            ctx.info(duration > 0 ? "Scanning for " + (duration / 1000.0) + "s, press Ctrl-C to stop..." : "Scanning, press Ctrl-C to stop...");

        Set<String> seen = new HashSet<>();
        long deadline = duration > 0 ? SystemClock.elapsedRealtime() + duration : Long.MAX_VALUE;
        try {
            while (SystemClock.elapsedRealtime() < deadline && (limit == 0 || seen.size() < limit)) {
                Object event;
                try {
                    event = events.poll(Math.min(500, Math.max(1, deadline - SystemClock.elapsedRealtime())), TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                ctx.ensureConnected();
                if (event == null) continue;
                if (event instanceof String) throw CommandException.failure("BLE scan failed: " + event);

                ScanResult result = (ScanResult) event;
                if (result.getRssi() < minRssi) continue;
                if (nameFilter != null) {
                    String name = BleAdvertisement.deviceName(result);
                    if (name == null || !name.toLowerCase(Locale.ROOT).contains(nameFilter.toLowerCase(Locale.ROOT))) continue;
                }
                boolean isNew = seen.add(result.getDevice().getAddress());
                if (!isNew && !all) continue;
                ctx.emitStreamItem(BleAdvertisement.toMap(result), BleAdvertisement.toLine(result));
            }
        } finally {
            new Handler(Looper.getMainLooper()).post(scanner::stop);
        }
        if (!ctx.json) ctx.info("Found " + seen.size() + " device" + (seen.size() == 1 ? "" : "s") + ".");
    }

    private void list(@NonNull CommandContext ctx) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (GattConnection connection : GattManager.get().getConnections()) {
            if (!connection.isConnected()) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("address", connection.getAddress());
            row.put("name", connection.getName());
            row.put("mtu", connection.getMtu());
            row.put("connected_seconds", connection.getConnectedForMillis() / 1000);
            rows.add(row);
        }
        ctx.emitTable(rows, new String[]{"address", "mtu", "connected_seconds", "name"},
            new String[]{"ADDRESS", "MTU", "SECONDS", "NAME"}, "No open BLE connections.");
    }

    private void disconnect(@NonNull CommandContext ctx, @NonNull Args args) throws CommandException {
        if (args.flag("all")) {
            int count = GattManager.get().getConnections().size();
            GattManager.get().disconnectAll();
            ctx.info("Closed " + count + " connection" + (count == 1 ? "" : "s") + ".");
            return;
        }
        String address = GattManager.normalizeAddress(args.requirePositional(0, "address"));
        if (!GattManager.get().disconnect(address)) throw CommandException.failure("Not connected to " + address);
        ctx.info("Disconnected from " + address + ".");
    }

    private void connected(@NonNull CommandContext ctx, @NonNull GattConnection connection, boolean existed) throws CommandException {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("address", connection.getAddress());
        result.put("name", connection.getName());
        result.put("already_connected", existed);
        result.put("mtu", connection.getMtu());
        result.put("services", connection.describeServices().size());
        ctx.emit(result);
        if (!ctx.json)
            ctx.info("Connection stays open until \"" + DeviceApi.CLI_NAME + " ble disconnect " + connection.getAddress() + "\".");
    }

    private void services(@NonNull CommandContext ctx, @NonNull GattConnection connection) throws CommandException {
        List<Map<String, Object>> services = connection.describeServices();
        if (ctx.json) {
            ctx.out.println(com.termux.app.device.Json.toPrettyJson(services));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> service : services) {
            sb.append("Service ").append(service.get("uuid"));
            if (service.get("name") != null) sb.append(" (").append(service.get("name")).append(')');
            sb.append('\n');
            //noinspection unchecked
            for (Map<String, Object> characteristic : (List<Map<String, Object>>) service.get("characteristics")) {
                String label = characteristic.get("uuid") + (characteristic.get("name") != null ? " (" + characteristic.get("name") + ")" : "");
                sb.append("  ").append(TextFormat.pad(label, 44)).append(" [")
                    .append(TextFormat.scalar(characteristic.get("properties"))).append("]\n");
            }
        }
        ctx.out.print(sb.toString());
    }

    @Nullable
    private static UUID optionalServiceUuid(@NonNull Args args) throws CommandException {
        return args.option("service") != null ? parseUuid(args.option("service")) : null;
    }

    @NonNull
    private static UUID parseUuid(@NonNull String value) throws CommandException {
        try {
            return BleUuids.parse(value);
        } catch (IllegalArgumentException e) {
            throw CommandException.usage(e.getMessage());
        }
    }

    private void read(@NonNull CommandContext ctx, @NonNull GattConnection connection, @NonNull Args args, long timeout)
        throws CommandException {
        BluetoothGattCharacteristic characteristic = connection.findCharacteristic(optionalServiceUuid(args),
            parseUuid(args.requirePositional(1, "uuid")));
        byte[] value = connection.read(characteristic, timeout, ctx::ensureConnected);
        if (ctx.json) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("characteristic", BleUuids.format(characteristic.getUuid()));
            result.putAll(Bytes.describe(value));
            ctx.emit(result);
        } else {
            ctx.out.println(Bytes.describeLine(value));
        }
    }

    private void write(@NonNull CommandContext ctx, @NonNull GattConnection connection, @NonNull Args args, long timeout)
        throws CommandException {
        BluetoothGattCharacteristic characteristic = connection.findCharacteristic(optionalServiceUuid(args),
            parseUuid(args.requirePositional(1, "uuid")));

        byte[] value;
        try {
            if (args.option("text") != null) value = args.option("text").getBytes(StandardCharsets.UTF_8);
            else if (args.option("base64") != null) value = Bytes.fromBase64(args.option("base64"));
            else value = Bytes.fromHex(args.requirePositional(2, "hex value"));
        } catch (IllegalArgumentException e) {
            throw CommandException.usage(e.getMessage());
        }

        boolean withResponse = !args.flag("no-response");
        if (withResponse && (characteristic.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0)
            withResponse = false; // Only write-without-response is supported.
        connection.write(characteristic, value, withResponse, timeout, ctx::ensureConnected);
        if (!ctx.json) ctx.info("Wrote " + value.length + " byte" + (value.length == 1 ? "" : "s") + " to " +
            BleUuids.describe(characteristic.getUuid()) + ".");
        else emitValue(ctx, "written", value.length);
    }

    private void notifications(@NonNull CommandContext ctx, @NonNull GattConnection connection, @NonNull Args args, long timeout)
        throws CommandException {
        BluetoothGattCharacteristic characteristic = connection.findCharacteristic(optionalServiceUuid(args),
            parseUuid(args.requirePositional(1, "uuid")));
        long duration = args.durationMillisOption("duration", 0, 86_400_000);
        int count = args.intOption("count", 0, 0, Integer.MAX_VALUE);

        LinkedBlockingQueue<Object> events = new LinkedBlockingQueue<>();
        GattConnection.NotificationListener listener = new GattConnection.NotificationListener() {
            @Override
            public void onNotification(@NonNull BluetoothGattCharacteristic changed, @NonNull byte[] value) {
                if (changed == characteristic) events.add(value);
            }

            @Override
            public void onDisconnected(int status) {
                events.add(status);
            }
        };

        connection.subscribe(characteristic, listener, timeout, ctx::ensureConnected);
        String uuid = BleUuids.format(characteristic.getUuid());
        if (!ctx.json) ctx.info("Listening for " + BleUuids.describe(characteristic.getUuid()) + ", press Ctrl-C to stop...");
        SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
        int received = 0;
        long deadline = duration > 0 ? SystemClock.elapsedRealtime() + duration : Long.MAX_VALUE;
        try {
            while (SystemClock.elapsedRealtime() < deadline && (count == 0 || received < count)) {
                Object event;
                try {
                    event = events.poll(500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                ctx.ensureConnected();
                if (event == null) continue;
                if (event instanceof Integer)
                    throw CommandException.failure("Device disconnected: " + GattConnection.describeStatus((Integer) event));
                byte[] value = (byte[]) event;
                received++;
                long now = System.currentTimeMillis();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("time", now);
                item.put("characteristic", uuid);
                item.putAll(Bytes.describe(value));
                ctx.emitStreamItem(item, timeFormat.format(new Date(now)) + "  " + Bytes.describeLine(value));
            }
        } finally {
            connection.unsubscribe(characteristic, listener);
        }
    }

    private void priority(@NonNull CommandContext ctx, @NonNull GattConnection connection, @NonNull String value)
        throws CommandException {
        int priority;
        switch (value) {
            case "high": priority = BluetoothGatt.CONNECTION_PRIORITY_HIGH; break;
            case "balanced": priority = BluetoothGatt.CONNECTION_PRIORITY_BALANCED; break;
            case "low": priority = BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER; break;
            default: throw CommandException.usage("Priority must be high, balanced or low");
        }
        if (!connection.requestConnectionPriority(priority)) throw CommandException.failure("Connection priority request failed");
        ctx.info("Requested " + value + " connection priority.");
    }

    /** Used by the Device Tools screen to show the same advertisement details as the CLI. */
    @NonNull
    public static List<String> describeForUi(@NonNull ScanResult result) {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Object> entry : BleAdvertisement.toMap(result).entrySet()) {
            if (entry.getKey().equals("raw")) continue;
            Object value = entry.getValue();
            if (value instanceof List && ((List<?>) value).isEmpty()) continue;
            lines.add(TextFormat.humanize(entry.getKey()) + ": " + TextFormat.scalar(value));
        }
        return lines;
    }

}
