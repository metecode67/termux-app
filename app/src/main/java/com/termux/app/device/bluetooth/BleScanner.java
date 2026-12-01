package com.termux.app.device.bluetooth;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * Thin wrapper around {@link BluetoothLeScanner} used by both the {@code nova ble scan} command and
 * the Device Tools screen. Results are delivered on the main thread.
 */
@SuppressLint("MissingPermission") // Callers check permissions with DevicePermissions, and handle SecurityException.
public final class BleScanner {

    public interface Listener {
        void onResult(@NonNull ScanResult result);
        void onFailed(@NonNull String message);
    }

    @NonNull private final BluetoothLeScanner mScanner;
    @Nullable private ScanCallback mCallback;

    private BleScanner(@NonNull BluetoothLeScanner scanner) {
        mScanner = scanner;
    }

    /** @return The default adapter, or null if the device has no Bluetooth. */
    @Nullable
    public static BluetoothAdapter getAdapter(@NonNull Context context) {
        BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        return manager != null ? manager.getAdapter() : null;
    }

    /**
     * @return A scanner, or null if Bluetooth is off (Android only provides a scanner while it is on).
     */
    @Nullable
    public static BleScanner create(@NonNull BluetoothAdapter adapter) {
        if (!adapter.isEnabled()) return null;
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        return scanner != null ? new BleScanner(scanner) : null;
    }

    public synchronized void start(@Nullable List<ScanFilter> filters, boolean lowLatency, @NonNull Listener listener) {
        stop();
        ScanSettings settings = new ScanSettings.Builder()
            .setScanMode(lowLatency ? ScanSettings.SCAN_MODE_LOW_LATENCY : ScanSettings.SCAN_MODE_BALANCED)
            .setReportDelay(0)
            .build();
        mCallback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                listener.onResult(result);
            }

            @Override
            public void onBatchScanResults(List<ScanResult> results) {
                for (ScanResult result : results) listener.onResult(result);
            }

            @Override
            public void onScanFailed(int errorCode) {
                listener.onFailed(describeScanError(errorCode));
            }
        };
        mScanner.startScan(filters, settings, mCallback);
    }

    public synchronized void stop() {
        if (mCallback == null) return;
        try {
            mScanner.stopScan(mCallback);
        } catch (IllegalStateException | SecurityException e) {
            // Bluetooth was turned off while scanning, or permission revoked: scan is already stopped.
        }
        mCallback = null;
    }

    @NonNull
    public static String describeScanError(int errorCode) {
        switch (errorCode) {
            case ScanCallback.SCAN_FAILED_ALREADY_STARTED:
                return "scan already started";
            case ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED:
                return "could not register scanner, Android may be throttling scans (max 5 per 30 seconds), try again shortly";
            case ScanCallback.SCAN_FAILED_INTERNAL_ERROR:
                return "internal Bluetooth error";
            case ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED:
                return "BLE scanning is not supported on this device";
            case 5: // SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES
                return "out of Bluetooth hardware resources";
            case 6: // SCAN_FAILED_SCANNING_TOO_FREQUENTLY
                return "scanning too frequently, wait 30 seconds and try again";
            default:
                return "scan failed with error " + errorCode;
        }
    }

}
