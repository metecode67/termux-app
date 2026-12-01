package com.termux.app.device;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Runtime permissions needed by device commands. Which permissions apply depends on both the
 * Android version and the app's target SDK, since apps targeting older SDKs keep the legacy
 * Bluetooth permissions (granted at install) and use location permission for scans.
 */
public final class DevicePermissions {

    /** How long commands wait for the user to answer a permission prompt. */
    public static final long PROMPT_TIMEOUT_MS = 60_000;

    private DevicePermissions() {}

    private static boolean usesAndroid12BluetoothPermissions(@NonNull Context context) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.getApplicationInfo().targetSdkVersion >= Build.VERSION_CODES.S;
    }

    @NonNull
    public static String[] location() {
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
    }

    /** Permissions for Bluetooth classic discovery and BLE scans. */
    @NonNull
    public static String[] bluetoothScan(@NonNull Context context) {
        if (usesAndroid12BluetoothPermissions(context))
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        return location();
    }

    /** Permissions for connecting to devices, reading names and listing paired devices. */
    @NonNull
    public static String[] bluetoothConnect(@NonNull Context context) {
        if (usesAndroid12BluetoothPermissions(context))
            return new String[]{Manifest.permission.BLUETOOTH_CONNECT};
        return new String[0];
    }

    /** Permissions for Wi-Fi scan results and the SSID of the connected network. */
    @NonNull
    public static String[] wifiScan() {
        return location();
    }

    /** Every runtime permission device commands may use. */
    @NonNull
    public static String[] all(@NonNull Context context) {
        Set<String> all = new LinkedHashSet<>(Arrays.asList(location()));
        all.addAll(Arrays.asList(bluetoothScan(context)));
        all.addAll(Arrays.asList(bluetoothConnect(context)));
        return all.toArray(new String[0]);
    }

    public static boolean isGranted(@NonNull Context context, @NonNull String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    @NonNull
    public static List<String> missing(@NonNull Context context, @NonNull String[] permissions) {
        List<String> missing = new ArrayList<>();
        for (String permission : permissions)
            if (!isGranted(context, permission)) missing.add(permission);
        // Coarse location is only an alternative to fine location, don't require both.
        if (missing.contains(Manifest.permission.ACCESS_COARSE_LOCATION) && !missing.contains(Manifest.permission.ACCESS_FINE_LOCATION))
            missing.remove(Manifest.permission.ACCESS_COARSE_LOCATION);
        return missing;
    }

    /** Location services must be on for Bluetooth and Wi-Fi scans to return results. */
    @SuppressWarnings("deprecation")
    public static boolean isLocationEnabled(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            LocationManager locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            return locationManager != null && locationManager.isLocationEnabled();
        }
        try {
            return Settings.Secure.getInt(context.getContentResolver(), Settings.Secure.LOCATION_MODE) != Settings.Secure.LOCATION_MODE_OFF;
        } catch (Settings.SettingNotFoundException e) {
            return true;
        }
    }

    /**
     * Make sure permissions are granted, prompting the user in the app if needed.
     *
     * @param what Description of what needs the permissions, used in messages.
     * @throws CommandException if permissions are still missing after prompting.
     */
    public static void ensure(@NonNull CommandContext ctx, @NonNull String[] permissions, @NonNull String what)
        throws CommandException {
        List<String> missing = missing(ctx.context, permissions);
        if (missing.isEmpty()) return;

        ctx.info("Permission needed for " + what + ": " + shortNames(missing) + ". Approve the prompt in the app...");
        PermissionRequestActivity.Result result = PermissionRequestActivity.request(ctx.context,
            missing.toArray(new String[0]), PROMPT_TIMEOUT_MS, ctx::ensureConnected);

        missing = missing(ctx.context, permissions);
        if (missing.isEmpty()) return;

        if (result == PermissionRequestActivity.Result.TIMED_OUT) {
            throw CommandException.permission("Timed out waiting for permission " + shortNames(missing) +
                ". Open the app so the prompt can be shown, or run \"" + DeviceApi.CLI_NAME + " perm request\".");
        }
        throw CommandException.permission("Permission " + shortNames(missing) + " denied for " + what +
            ". If the prompt no longer appears, run \"" + DeviceApi.CLI_NAME + " perm settings\" and allow it there.");
    }

    @NonNull
    public static String shortNames(@NonNull List<String> permissions) {
        StringBuilder sb = new StringBuilder();
        for (String permission : permissions) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(permission.substring(permission.lastIndexOf('.') + 1));
        }
        return sb.toString();
    }

    /** Open the app's system settings page, where permissions can be granted manually. */
    public static void openAppSettings(@NonNull Context context) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", context.getPackageName(), null));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

}
