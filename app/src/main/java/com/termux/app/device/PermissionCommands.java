package com.termux.app.device;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.net.wifi.WifiManager;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code nova perm}: show and request the permissions device commands need. */
public final class PermissionCommands implements CommandGroup {

    @NonNull @Override public String name() { return "perm"; }

    @NonNull @Override public String summary() { return "Show or grant permissions device commands need"; }

    @NonNull
    @Override
    public String help() {
        String cli = DeviceApi.CLI_NAME;
        return "Usage: " + cli + " perm <command>\n\n" +
            "Commands:\n" +
            "  status     Show permissions and whether Bluetooth, Wi-Fi and location are on\n" +
            "  request    Prompt for all missing permissions\n" +
            "  settings   Open the app's system settings page to change permissions\n";
    }

    @Override
    public void run(@NonNull CommandContext ctx, @NonNull List<String> args) throws CommandException {
        String command = args.get(0);
        switch (command) {
            case "status":
                status(ctx);
                break;
            case "request": {
                List<String> missing = DevicePermissions.missing(ctx.context, DevicePermissions.all(ctx.context));
                if (missing.isEmpty()) {
                    ctx.info("All device permissions are already granted.");
                    return;
                }
                DevicePermissions.ensure(ctx, DevicePermissions.all(ctx.context), "device commands");
                ctx.info("Permissions granted.");
                break;
            }
            case "settings":
                DevicePermissions.openAppSettings(ctx.context);
                ctx.info("Opened app settings. Allow the permissions under \"Permissions\".");
                break;
            default:
                throw CommandException.usage("Unknown perm command \"" + command + "\"");
        }
    }

    private void status(@NonNull CommandContext ctx) {
        Context context = ctx.context;
        Map<String, Object> result = new LinkedHashMap<>();

        Map<String, Object> permissions = new LinkedHashMap<>();
        for (String permission : DevicePermissions.all(context)) {
            String shortName = DevicePermissions.shortNames(Arrays.asList(permission));
            permissions.put(shortName, DevicePermissions.isGranted(context, permission) ? "granted" : "missing");
        }
        result.put("permissions", permissions);

        Map<String, Object> services = new LinkedHashMap<>();
        BluetoothManager bluetoothManager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        services.put("bluetooth", adapter == null ? "unsupported" : (isEnabled(adapter) ? "on" : "off"));
        WifiManager wifiManager = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        services.put("wifi", wifiManager == null ? "unsupported" : (wifiManager.isWifiEnabled() ? "on" : "off"));
        services.put("location", DevicePermissions.isLocationEnabled(context) ? "on" : "off");
        result.put("services", services);
        result.put("device_api_server", DeviceApiServer.isRunning() ? "running" : "stopped");

        ctx.emit(result);
    }

    private static boolean isEnabled(@NonNull BluetoothAdapter adapter) {
        try {
            return adapter.isEnabled();
        } catch (SecurityException e) {
            return false;
        }
    }

}
