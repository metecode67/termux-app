package com.termux.app.device.bluetooth;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.app.device.Args;
import com.termux.app.device.CommandContext;
import com.termux.app.device.CommandException;
import com.termux.app.device.CommandGroup;
import com.termux.app.device.DeviceApi;
import com.termux.app.device.DevicePermissions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** {@code nova bt}: Bluetooth adapter state, paired devices, classic discovery and pairing. */
@SuppressLint("MissingPermission") // Permissions are checked with DevicePermissions.ensure().
public final class BluetoothCommands implements CommandGroup {

    @NonNull @Override public String name() { return "bt"; }

    @NonNull @Override public String summary() { return "Bluetooth adapter, paired devices, discovery and pairing"; }

    @NonNull
    @Override
    public String help() {
        String cli = DeviceApi.CLI_NAME;
        return "Usage: " + cli + " bt <command> [options]\n\n" +
            "Commands:\n" +
            "  status                 Show adapter state and supported features\n" +
            "  on | off               Turn Bluetooth on or off\n" +
            "  paired                 List paired (bonded) devices\n" +
            "  scan [-d SECONDS]      Discover nearby classic Bluetooth devices (default 12s)\n" +
            "  pair <ADDRESS>         Pair with a device, confirm the prompt on screen\n" +
            "  unpair <ADDRESS>       Remove a paired device\n\n" +
            "For Bluetooth Low Energy devices use \"" + cli + " ble\".\n";
    }

    @Override
    public void run(@NonNull CommandContext ctx, @NonNull List<String> rawArgs) throws CommandException {
        String command = rawArgs.get(0);
        Args args = Args.parse(rawArgs.subList(1, rawArgs.size()), Args.names("duration"), Args.aliases("d", "duration"));
        BluetoothAdapter adapter = requireAdapter(ctx.context);
        switch (command) {
            case "status": case "info":
                status(ctx, adapter);
                break;
            case "on": case "enable":
                setEnabled(ctx, adapter, true);
                break;
            case "off": case "disable":
                setEnabled(ctx, adapter, false);
                break;
            case "paired": case "bonded":
                paired(ctx, adapter);
                break;
            case "scan": case "discover":
                scan(ctx, adapter, args.durationMillisOption("duration", 12_000, 300_000));
                break;
            case "pair":
                pair(ctx, adapter, GattManager.normalizeAddress(args.requirePositional(0, "address")));
                break;
            case "unpair":
                unpair(ctx, adapter, GattManager.normalizeAddress(args.requirePositional(0, "address")));
                break;
            default:
                throw CommandException.usage("Unknown bt command \"" + command + "\"");
        }
    }

    @NonNull
    static BluetoothAdapter requireAdapter(@NonNull Context context) throws CommandException {
        BluetoothAdapter adapter = BleScanner.getAdapter(context);
        if (adapter == null) throw CommandException.unavailable("This device does not have Bluetooth");
        return adapter;
    }

    static void requireEnabled(@NonNull BluetoothAdapter adapter) throws CommandException {
        if (!adapter.isEnabled())
            throw CommandException.unavailable("Bluetooth is off, turn it on with \"" + DeviceApi.CLI_NAME + " bt on\"");
    }

    private void status(@NonNull CommandContext ctx, @NonNull BluetoothAdapter adapter) throws CommandException {
        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothConnect(ctx.context), "reading Bluetooth state");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", adapter.isEnabled());
        result.put("state", describeState(adapter.getState()));
        result.put("name", adapter.getName());
        result.put("discovering", adapter.isDiscovering());
        result.put("paired_devices", adapter.isEnabled() ? adapter.getBondedDevices().size() : null);
        result.put("connected_gatt_devices", GattManager.get().getConnections().size());

        Map<String, Object> features = new LinkedHashMap<>();
        features.put("le", ctx.context.getPackageManager().hasSystemFeature("android.hardware.bluetooth_le"));
        features.put("le_multiple_advertisement", adapter.isMultipleAdvertisementSupported());
        features.put("le_offloaded_filtering", adapter.isOffloadedFilteringSupported());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            features.put("le_2m_phy", adapter.isLe2MPhySupported());
            features.put("le_coded_phy", adapter.isLeCodedPhySupported());
            features.put("le_extended_advertising", adapter.isLeExtendedAdvertisingSupported());
            features.put("le_max_advertising_data_length", adapter.getLeMaximumAdvertisingDataLength());
        }
        result.put("features", features);
        ctx.emit(result);
    }

    @NonNull
    private static String describeState(int state) {
        switch (state) {
            case BluetoothAdapter.STATE_ON: return "on";
            case BluetoothAdapter.STATE_OFF: return "off";
            case BluetoothAdapter.STATE_TURNING_ON: return "turning on";
            case BluetoothAdapter.STATE_TURNING_OFF: return "turning off";
            default: return "unknown (" + state + ")";
        }
    }

    @SuppressWarnings("deprecation")
    private void setEnabled(@NonNull CommandContext ctx, @NonNull BluetoothAdapter adapter, boolean enable) throws CommandException {
        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothConnect(ctx.context), "changing Bluetooth state");
        if (adapter.isEnabled() == enable) {
            ctx.info("Bluetooth is already " + (enable ? "on" : "off") + ".");
            return;
        }

        boolean started;
        try {
            // Apps targeting Android 13+ can't toggle Bluetooth directly, this app's target SDK still can.
            started = enable ? adapter.enable() : adapter.disable();
        } catch (SecurityException e) {
            started = false;
        }

        long timeout = 10_000;
        if (!started) {
            if (enable) {
                Intent intent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.context.startActivity(intent);
                ctx.info("Asked Android to turn on Bluetooth, approve the prompt on screen...");
            } else {
                Intent intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.context.startActivity(intent);
                ctx.info("Android does not allow turning Bluetooth off directly here, opened Bluetooth settings.");
            }
            timeout = DevicePermissions.PROMPT_TIMEOUT_MS;
        }

        long deadline = SystemClock.elapsedRealtime() + timeout;
        while (adapter.isEnabled() != enable) {
            if (SystemClock.elapsedRealtime() > deadline)
                throw CommandException.timeout("Bluetooth did not turn " + (enable ? "on" : "off") + " in time");
            ctx.sleep(250);
        }
        ctx.info("Bluetooth is " + (enable ? "on" : "off") + ".");
    }

    private void paired(@NonNull CommandContext ctx, @NonNull BluetoothAdapter adapter) throws CommandException {
        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothConnect(ctx.context), "listing paired devices");
        requireEnabled(adapter);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BluetoothDevice device : adapter.getBondedDevices()) rows.add(describeDevice(device, null));
        Collections.sort(rows, (a, b) -> String.valueOf(a.get("name")).compareToIgnoreCase(String.valueOf(b.get("name"))));
        ctx.emitTable(rows, new String[]{"address", "type", "class", "name"},
            new String[]{"ADDRESS", "TYPE", "CLASS", "NAME"}, "No paired devices.");
    }

    @NonNull
    static Map<String, Object> describeDevice(@NonNull BluetoothDevice device, @Nullable Integer rssi) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("address", device.getAddress());
        map.put("name", device.getName());
        if (rssi != null) map.put("rssi", rssi);
        map.put("type", describeType(device.getType()));
        BluetoothClass bluetoothClass = device.getBluetoothClass();
        map.put("class", bluetoothClass != null ? describeMajorClass(bluetoothClass.getMajorDeviceClass()) : null);
        map.put("bonded", device.getBondState() == BluetoothDevice.BOND_BONDED);
        return map;
    }

    @NonNull
    private static String describeType(int type) {
        switch (type) {
            case BluetoothDevice.DEVICE_TYPE_CLASSIC: return "classic";
            case BluetoothDevice.DEVICE_TYPE_LE: return "le";
            case BluetoothDevice.DEVICE_TYPE_DUAL: return "dual";
            default: return "unknown";
        }
    }

    @NonNull
    private static String describeMajorClass(int majorClass) {
        switch (majorClass) {
            case BluetoothClass.Device.Major.AUDIO_VIDEO: return "audio/video";
            case BluetoothClass.Device.Major.COMPUTER: return "computer";
            case BluetoothClass.Device.Major.HEALTH: return "health";
            case BluetoothClass.Device.Major.IMAGING: return "imaging";
            case BluetoothClass.Device.Major.MISC: return "misc";
            case BluetoothClass.Device.Major.NETWORKING: return "networking";
            case BluetoothClass.Device.Major.PERIPHERAL: return "peripheral";
            case BluetoothClass.Device.Major.PHONE: return "phone";
            case BluetoothClass.Device.Major.TOY: return "toy";
            case BluetoothClass.Device.Major.WEARABLE: return "wearable";
            default: return "uncategorized";
        }
    }

    private void scan(@NonNull CommandContext ctx, @NonNull BluetoothAdapter adapter, long durationMillis) throws CommandException {
        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothScan(ctx.context), "Bluetooth discovery");
        requireEnabled(adapter);
        if (!DevicePermissions.isLocationEnabled(ctx.context))
            ctx.info("Warning: location services are off, Android may not report any devices.");

        LinkedBlockingQueue<Intent> events = new LinkedBlockingQueue<>();
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                events.add(intent);
            }
        };
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        ContextCompat.registerReceiver(ctx.context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);

        Set<String> seen = new HashSet<>();
        try {
            if (adapter.isDiscovering()) adapter.cancelDiscovery();
            if (!adapter.startDiscovery()) throw CommandException.failure("Could not start discovery");
            if (!ctx.json) ctx.info("Discovering for " + (durationMillis / 1000) + "s, press Ctrl-C to stop...");

            long deadline = SystemClock.elapsedRealtime() + durationMillis;
            boolean finished = false;
            while (!finished && SystemClock.elapsedRealtime() < deadline) {
                Intent event;
                try {
                    event = events.poll(Math.min(500, Math.max(1, deadline - SystemClock.elapsedRealtime())), TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                ctx.ensureConnected();
                if (event == null) continue;
                if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(event.getAction())) {
                    finished = true;
                    continue;
                }
                BluetoothDevice device = event.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null || !seen.add(device.getAddress())) continue;
                short rssi = event.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                Map<String, Object> map = describeDevice(device, rssi == Short.MIN_VALUE ? null : (int) rssi);
                ctx.emitStreamItem(map, String.format(Locale.ROOT, "%s  %s  %-8s %s",
                    device.getAddress(), rssi == Short.MIN_VALUE ? "   ? dBm" : String.format(Locale.ROOT, "%4d dBm", rssi),
                    map.get("type"), map.get("name") != null ? map.get("name") : "(unnamed)"));
            }
        } finally {
            adapter.cancelDiscovery();
            ctx.context.unregisterReceiver(receiver);
        }
        if (!ctx.json) ctx.info("Found " + seen.size() + " device" + (seen.size() == 1 ? "" : "s") + ".");
    }

    private void pair(@NonNull CommandContext ctx, @NonNull BluetoothAdapter adapter, @NonNull String address) throws CommandException {
        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothConnect(ctx.context), "pairing");
        requireEnabled(adapter);
        BluetoothDevice device = adapter.getRemoteDevice(address);
        if (device.getBondState() == BluetoothDevice.BOND_BONDED) {
            ctx.info(address + " is already paired.");
            return;
        }
        if (!device.createBond()) throw CommandException.failure("Could not start pairing with " + address);
        ctx.info("Pairing with " + address + ", confirm the prompt on screen if one appears...");
        long deadline = SystemClock.elapsedRealtime() + DevicePermissions.PROMPT_TIMEOUT_MS;
        while (device.getBondState() == BluetoothDevice.BOND_BONDING) {
            if (SystemClock.elapsedRealtime() > deadline) throw CommandException.timeout("Pairing with " + address + " timed out");
            ctx.sleep(250);
        }
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) throw CommandException.failure("Pairing with " + address + " failed");
        ctx.info("Paired with " + address + ".");
    }

    private void unpair(@NonNull CommandContext ctx, @NonNull BluetoothAdapter adapter, @NonNull String address) throws CommandException {
        DevicePermissions.ensure(ctx, DevicePermissions.bluetoothConnect(ctx.context), "unpairing");
        requireEnabled(adapter);
        BluetoothDevice device = adapter.getRemoteDevice(address);
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
            ctx.info(address + " is not paired.");
            return;
        }
        boolean removed;
        try {
            // BluetoothDevice.removeBond() is not public API, but is accessible to this app's target SDK.
            removed = (Boolean) BluetoothDevice.class.getMethod("removeBond").invoke(device);
        } catch (ReflectiveOperationException | RuntimeException e) {
            removed = false;
        }
        if (!removed) {
            ctx.context.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            throw CommandException.failure("Could not unpair " + address + " directly, opened Bluetooth settings to do it there");
        }
        ctx.info("Unpaired " + address + ".");
    }

}
