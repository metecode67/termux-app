package com.termux.app.device;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.ScanResult;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.termux.R;
import com.termux.app.device.bluetooth.BleAdvertisement;
import com.termux.app.device.bluetooth.BleCommands;
import com.termux.app.device.bluetooth.BleScanner;
import com.termux.app.device.bluetooth.GattManager;
import com.termux.app.device.net.WifiController;
import com.termux.shared.logger.Logger;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Touch friendly Bluetooth LE, Wi-Fi and network tools, for when typing commands is not
 * convenient. Uses the same implementation as the {@code nova} command line client.
 */
@SuppressLint("MissingPermission") // Permissions are requested with ensurePermissions().
public class DeviceToolsActivity extends AppCompatActivity {

    private static final String LOG_TAG = "DeviceToolsActivity";
    private static final int REQUEST_PERMISSIONS = 1;
    private static final long BLE_SCAN_DURATION_MS = 20_000;
    private static final long LIST_REFRESH_INTERVAL_MS = 500;

    private enum Tab { BLUETOOTH, WIFI, NETWORK }

    /** A list row with a title, a subtitle and an action when tapped. */
    private static final class Row {
        final String title;
        final String subtitle;
        final Runnable onClick;

        Row(String title, String subtitle, Runnable onClick) {
            this.title = title;
            this.subtitle = subtitle;
            this.onClick = onClick;
        }
    }

    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private Tab mTab = Tab.BLUETOOTH;
    private TextView mStatus;
    private TextView mHint;
    private TextView mEmpty;
    private TextView mDetails;
    private ScrollView mDetailsScroll;
    private ListView mList;
    private ProgressBar mProgress;
    private MaterialButton mPrimaryAction;
    private MaterialButton mSecondaryAction;
    private ArrayAdapter<Row> mAdapter;
    @Nullable private Runnable mAfterPermissionsGranted;

    @Nullable private BleScanner mBleScanner;
    private final Map<String, ScanResult> mBleResults = new LinkedHashMap<>();
    private boolean mBleListRefreshPending;
    private final Runnable mStopBleScan = this::stopBleScan;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_device_tools);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.device_tools_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        mStatus = findViewById(R.id.device_tools_status);
        mHint = findViewById(R.id.device_tools_hint);
        mEmpty = findViewById(R.id.device_tools_empty);
        mDetails = findViewById(R.id.device_tools_details);
        mDetailsScroll = findViewById(R.id.device_tools_details_scroll);
        mList = findViewById(R.id.device_tools_list);
        mProgress = findViewById(R.id.device_tools_progress);
        mPrimaryAction = findViewById(R.id.device_tools_primary_action);
        mSecondaryAction = findViewById(R.id.device_tools_secondary_action);

        mAdapter = new ArrayAdapter<Row>(this, android.R.layout.simple_list_item_2, android.R.id.text1) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                Row row = getItem(position);
                if (row != null) {
                    ((TextView) view.findViewById(android.R.id.text1)).setText(row.title);
                    TextView subtitle = view.findViewById(android.R.id.text2);
                    subtitle.setText(row.subtitle);
                    subtitle.setTypeface(android.graphics.Typeface.MONOSPACE);
                }
                return view;
            }
        };
        mList.setAdapter(mAdapter);
        mList.setEmptyView(mEmpty);
        mList.setOnItemClickListener((parent, view, position, id) -> {
            Row row = mAdapter.getItem(position);
            if (row != null && row.onClick != null) row.onClick.run();
        });

        MaterialButtonToggleGroup tabs = findViewById(R.id.device_tools_tabs);
        tabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.device_tools_tab_wifi) switchTab(Tab.WIFI);
            else if (checkedId == R.id.device_tools_tab_network) switchTab(Tab.NETWORK);
            else switchTab(Tab.BLUETOOTH);
        });
        switchTab(Tab.BLUETOOTH);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopBleScan();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mHandler.removeCallbacksAndMessages(null);
        mExecutor.shutdownNow();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void switchTab(@NonNull Tab tab) {
        stopBleScan();
        mTab = tab;
        mAdapter.clear();
        boolean details = tab == Tab.NETWORK;
        mDetailsScroll.setVisibility(details ? View.VISIBLE : View.GONE);
        mList.setVisibility(details ? View.GONE : View.VISIBLE);
        mEmpty.setVisibility(details ? View.GONE : View.VISIBLE);
        switch (tab) {
            case BLUETOOTH:
                mEmpty.setText(R.string.device_tools_ble_empty);
                mHint.setText(getString(R.string.device_tools_ble_hint, DeviceApi.CLI_NAME));
                break;
            case WIFI:
                mEmpty.setText(R.string.device_tools_wifi_empty);
                mHint.setText(getString(R.string.device_tools_wifi_hint, DeviceApi.CLI_NAME));
                break;
            case NETWORK:
                mHint.setText(getString(R.string.device_tools_network_hint, DeviceApi.CLI_NAME));
                break;
        }
        refresh();
    }

    /** Update the status text and buttons of the current tab. */
    private void refresh() {
        switch (mTab) {
            case BLUETOOTH: refreshBluetooth(); break;
            case WIFI: refreshWifi(); break;
            case NETWORK: refreshNetwork(); break;
        }
    }

    // Bluetooth

    private void refreshBluetooth() {
        BluetoothAdapter adapter = BleScanner.getAdapter(this);
        if (adapter == null) {
            mStatus.setText(R.string.device_tools_bluetooth_unavailable);
            mPrimaryAction.setEnabled(false);
            mSecondaryAction.setEnabled(false);
            return;
        }
        boolean enabled = adapter.isEnabled();
        StringBuilder status = new StringBuilder();
        status.append(getString(R.string.device_tools_bluetooth_state, getString(enabled ? R.string.device_tools_on : R.string.device_tools_off)));
        if (enabled) {
            try {
                status.append('\n').append(getString(R.string.device_tools_bluetooth_paired, adapter.getBondedDevices().size()));
            } catch (SecurityException e) {
                // Count unknown without permission.
            }
        }
        status.append('\n').append(getString(R.string.device_tools_gatt_connections, GattManager.get().getConnections().size()));
        if (!DevicePermissions.isLocationEnabled(this))
            status.append('\n').append(getString(R.string.device_tools_location_off));
        mStatus.setText(status);

        mPrimaryAction.setEnabled(enabled);
        mPrimaryAction.setText(mBleScanner != null ? R.string.device_tools_stop_scan : R.string.device_tools_scan_ble);
        mPrimaryAction.setOnClickListener(v -> {
            if (mBleScanner != null) stopBleScan();
            else if (ensurePermissions(DevicePermissions.bluetoothScan(this), this::startBleScan)) startBleScan();
        });
        mSecondaryAction.setEnabled(true);
        mSecondaryAction.setText(enabled ? R.string.device_tools_bluetooth_turn_off : R.string.device_tools_bluetooth_turn_on);
        mSecondaryAction.setOnClickListener(v -> toggleBluetooth(adapter, !enabled));
    }

    @SuppressWarnings("deprecation")
    private void toggleBluetooth(@NonNull BluetoothAdapter adapter, boolean enable) {
        if (!ensurePermissions(DevicePermissions.bluetoothConnect(this), () -> toggleBluetooth(adapter, enable))) return;
        boolean started;
        try {
            started = enable ? adapter.enable() : adapter.disable();
        } catch (SecurityException e) {
            started = false;
        }
        if (!started) {
            startActivity(new Intent(enable ? BluetoothAdapter.ACTION_REQUEST_ENABLE : Settings.ACTION_BLUETOOTH_SETTINGS));
        }
        mHandler.postDelayed(this::refresh, 1500);
        mHandler.postDelayed(this::refresh, 4000);
    }

    private void startBleScan() {
        BluetoothAdapter adapter = BleScanner.getAdapter(this);
        BleScanner scanner = adapter != null ? BleScanner.create(adapter) : null;
        if (scanner == null) {
            Toast.makeText(this, R.string.device_tools_bluetooth_off_toast, Toast.LENGTH_SHORT).show();
            return;
        }
        mBleResults.clear();
        mAdapter.clear();
        mEmpty.setText(R.string.device_tools_scanning);
        try {
            scanner.start(null, true, new BleScanner.Listener() {
                @Override
                public void onResult(@NonNull ScanResult result) {
                    mBleResults.put(result.getDevice().getAddress(), result);
                    scheduleBleListRefresh();
                }

                @Override
                public void onFailed(@NonNull String message) {
                    Toast.makeText(DeviceToolsActivity.this, getString(R.string.device_tools_scan_failed, message), Toast.LENGTH_LONG).show();
                    stopBleScan();
                }
            });
        } catch (RuntimeException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to start BLE scan", e);
            Toast.makeText(this, getString(R.string.device_tools_scan_failed, e.getMessage()), Toast.LENGTH_LONG).show();
            return;
        }
        mBleScanner = scanner;
        mProgress.setVisibility(View.VISIBLE);
        mHandler.postDelayed(mStopBleScan, BLE_SCAN_DURATION_MS);
        refresh();
    }

    private void stopBleScan() {
        mHandler.removeCallbacks(mStopBleScan);
        if (mBleScanner != null) {
            mBleScanner.stop();
            mBleScanner = null;
        }
        mProgress.setVisibility(View.INVISIBLE);
        if (mTab == Tab.BLUETOOTH) {
            mEmpty.setText(R.string.device_tools_ble_empty);
            if (mStatus != null) refreshBluetooth();
        }
    }

    /** Coalesce list updates, since busy places produce many advertisements per second. */
    private void scheduleBleListRefresh() {
        if (mBleListRefreshPending) return;
        mBleListRefreshPending = true;
        mHandler.postDelayed(() -> {
            mBleListRefreshPending = false;
            if (mTab != Tab.BLUETOOTH) return;
            List<ScanResult> results = new ArrayList<>(mBleResults.values());
            Collections.sort(results, (a, b) -> Integer.compare(b.getRssi(), a.getRssi()));
            List<Row> rows = new ArrayList<>();
            for (ScanResult result : results) {
                String name = BleAdvertisement.deviceName(result);
                String summary = BleAdvertisement.summary(result);
                String subtitle = String.format(Locale.ROOT, "%s  %d dBm%s", result.getDevice().getAddress(),
                    result.getRssi(), summary.isEmpty() ? "" : "\n" + summary);
                rows.add(new Row(name != null ? name : getString(R.string.device_tools_unnamed), subtitle,
                    () -> showBleDevice(result)));
            }
            mAdapter.clear();
            mAdapter.addAll(rows);
        }, LIST_REFRESH_INTERVAL_MS);
    }

    private void showBleDevice(@NonNull ScanResult result) {
        String address = result.getDevice().getAddress();
        String name = BleAdvertisement.deviceName(result);
        StringBuilder message = new StringBuilder();
        for (String line : BleCommands.describeForUi(result)) message.append(line).append('\n');
        String command = DeviceApi.CLI_NAME + " ble services " + address;
        message.append('\n').append(getString(R.string.device_tools_ble_command_hint)).append('\n').append(command);
        new AlertDialog.Builder(this)
            .setTitle(name != null ? name : address)
            .setMessage(message.toString().trim())
            .setPositiveButton(R.string.device_tools_copy_command, (d, w) -> copyToClipboard(command))
            .setNeutralButton(R.string.device_tools_copy_address, (d, w) -> copyToClipboard(address))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // Wi-Fi

    private void refreshWifi() {
        mPrimaryAction.setText(R.string.device_tools_scan_wifi);
        mPrimaryAction.setEnabled(true);
        mPrimaryAction.setOnClickListener(v -> {
            if (ensurePermissions(DevicePermissions.wifiScan(), this::scanWifi)) scanWifi();
        });
        mSecondaryAction.setEnabled(true);

        WifiController wifi;
        try {
            wifi = WifiController.create(this);
        } catch (CommandException e) {
            mStatus.setText(e.getMessage());
            mPrimaryAction.setEnabled(false);
            mSecondaryAction.setEnabled(false);
            return;
        }
        boolean enabled = wifi.isEnabled();
        mSecondaryAction.setText(enabled ? R.string.device_tools_wifi_turn_off : R.string.device_tools_wifi_turn_on);
        mSecondaryAction.setOnClickListener(v -> {
            if (!wifi.setEnabled(!enabled))
                Toast.makeText(this, R.string.device_tools_wifi_panel_opened, Toast.LENGTH_SHORT).show();
            mHandler.postDelayed(this::refresh, 1500);
            mHandler.postDelayed(this::refresh, 4000);
        });

        mStatus.setText(R.string.device_tools_loading);
        boolean canReadName = DevicePermissions.missing(this, DevicePermissions.wifiScan()).isEmpty();
        mExecutor.execute(() -> {
            Map<String, Object> info = wifi.getInfo();
            // Keep the summary short, the full details are available with `nova wifi info`.
            Map<String, Object> summary = new LinkedHashMap<>();
            for (String key : new String[]{"enabled", "connected", "ssid", "signal", "band", "channel", "link_speed_mbps", "addresses", "gateways", "dns"})
                if (info.containsKey(key)) summary.put(key, info.get(key));
            String text = TextFormat.keyValues(summary).trim();
            if (Boolean.TRUE.equals(info.get("connected")) && info.get("ssid") == null)
                text += "\n" + getString(canReadName ? R.string.device_tools_location_off : R.string.device_tools_wifi_name_hidden);
            String finalText = text;
            mHandler.post(() -> {
                if (!isFinishing() && mTab == Tab.WIFI) mStatus.setText(finalText);
            });
        });
    }

    private void scanWifi() {
        mProgress.setVisibility(View.VISIBLE);
        mEmpty.setText(R.string.device_tools_scanning);
        mAdapter.clear();
        mExecutor.execute(() -> {
            List<android.net.wifi.ScanResult> results;
            String error = null;
            boolean fresh = true;
            try {
                WifiController.ScanOutcome outcome = WifiController.create(this).scan(15_000, null);
                results = outcome.results;
                fresh = outcome.fresh;
            } catch (CommandException | RuntimeException e) {
                results = Collections.emptyList();
                error = e.getMessage();
            }
            List<android.net.wifi.ScanResult> finalResults = results;
            String finalError = error;
            boolean finalFresh = fresh;
            mHandler.post(() -> {
                if (isFinishing() || mTab != Tab.WIFI) return;
                mProgress.setVisibility(View.INVISIBLE);
                mEmpty.setText(finalError != null ? finalError : getString(R.string.device_tools_wifi_empty));
                if (!finalFresh && finalError == null)
                    Toast.makeText(this, R.string.device_tools_wifi_throttled, Toast.LENGTH_SHORT).show();
                List<Row> rows = new ArrayList<>();
                for (android.net.wifi.ScanResult result : finalResults) {
                    Map<String, Object> info = WifiController.describe(result);
                    String ssid = info.get("ssid") != null ? (String) info.get("ssid") : getString(R.string.device_tools_hidden_network);
                    String subtitle = String.format(Locale.ROOT, "%s  %d dBm  ch %s (%s)  %s", result.BSSID, result.level,
                        info.get("channel"), info.get("band"), info.get("security"));
                    rows.add(new Row(ssid, subtitle, () -> showWifiNetwork(result, info)));
                }
                mAdapter.clear();
                mAdapter.addAll(rows);
            });
        });
    }

    private void showWifiNetwork(@NonNull android.net.wifi.ScanResult result, @NonNull Map<String, Object> info) {
        String ssid = (String) info.get("ssid");
        StringBuilder message = new StringBuilder();
        for (Map.Entry<String, Object> entry : info.entrySet())
            message.append(TextFormat.humanize(entry.getKey())).append(": ").append(TextFormat.scalar(entry.getValue())).append('\n');
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(ssid != null ? ssid : getString(R.string.device_tools_hidden_network))
            .setMessage(message.toString().trim())
            .setNegativeButton(android.R.string.cancel, null);
        if (ssid != null) {
            builder.setPositiveButton(R.string.device_tools_connect, (d, w) -> {
                if ("Open".equals(info.get("security"))) connectWifi(ssid, null);
                else askWifiPassword(ssid);
            });
            builder.setNeutralButton(R.string.device_tools_copy_ssid, (d, w) -> copyToClipboard(ssid));
        }
        builder.show();
    }

    private void askWifiPassword(@NonNull String ssid) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint(R.string.device_tools_password);
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.setPadding(padding, padding / 2, padding, 0);
        container.addView(input);
        new AlertDialog.Builder(this)
            .setTitle(getString(R.string.device_tools_connect_to, ssid))
            .setView(container)
            .setPositiveButton(R.string.device_tools_connect, (d, w) -> connectWifi(ssid, input.getText().toString()))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void connectWifi(@NonNull String ssid, @Nullable String password) {
        mProgress.setVisibility(View.VISIBLE);
        mExecutor.execute(() -> {
            String message;
            try {
                WifiController.ConnectOutcome outcome = WifiController.create(this).connect(ssid, password, false, 20_000, null);
                switch (outcome) {
                    case CONNECTED: message = getString(R.string.device_tools_wifi_connected, ssid); break;
                    case SUGGESTED: message = getString(R.string.device_tools_wifi_suggested, ssid); break;
                    default: message = getString(R.string.device_tools_wifi_connect_pending, ssid);
                }
            } catch (CommandException | RuntimeException e) {
                message = e.getMessage();
            }
            String finalMessage = message;
            mHandler.post(() -> {
                if (isFinishing()) return;
                mProgress.setVisibility(View.INVISIBLE);
                Toast.makeText(this, finalMessage, Toast.LENGTH_LONG).show();
                refresh();
            });
        });
    }

    // Network

    private void refreshNetwork() {
        mStatus.setText(R.string.device_tools_network_status);
        mPrimaryAction.setText(R.string.device_tools_refresh);
        mPrimaryAction.setEnabled(true);
        mPrimaryAction.setOnClickListener(v -> refresh());
        mSecondaryAction.setText(R.string.device_tools_network_settings);
        mSecondaryAction.setEnabled(true);
        mSecondaryAction.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)));
        mDetails.setText(R.string.device_tools_loading);
        runCommand(Arrays.asList("net", "info"), info ->
            runCommand(Arrays.asList("net", "interfaces"), interfaces -> {
                if (mTab == Tab.NETWORK) mDetails.setText(getString(R.string.device_tools_network_details, info, interfaces));
            }));
    }

    // Helpers

    private interface OutputCallback {
        void onOutput(@NonNull String output);
    }

    /** Run a device command in process on a background thread and deliver its combined output on the main thread. */
    private void runCommand(@NonNull List<String> args, @NonNull OutputCallback callback) {
        Context context = getApplicationContext();
        mExecutor.execute(() -> {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            CommandOutput out = new CommandOutput(frame -> {
                if (frame[0] == DeviceApiProtocol.FRAME_STDOUT || frame[0] == DeviceApiProtocol.FRAME_STDERR)
                    output.write(frame, DeviceApiProtocol.FRAME_HEADER_SIZE, frame.length - DeviceApiProtocol.FRAME_HEADER_SIZE);
                return true;
            });
            DeviceApi.createRouter().run(context, args, false, out);
            String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
            mHandler.post(() -> {
                if (!isFinishing()) callback.onOutput(text);
            });
        });
    }

    /** @return {@code true} if granted, otherwise requests them and runs {@code then} once granted. */
    private boolean ensurePermissions(@NonNull String[] permissions, @NonNull Runnable then) {
        List<String> missing = DevicePermissions.missing(this, permissions);
        if (missing.isEmpty()) return true;
        mAfterPermissionsGranted = then;
        ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQUEST_PERMISSIONS);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS) return;
        Runnable then = mAfterPermissionsGranted;
        mAfterPermissionsGranted = null;
        if (DevicePermissions.missing(this, permissions).isEmpty()) {
            if (then != null) then.run();
        } else {
            Toast.makeText(this, R.string.device_tools_permission_denied, Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private void copyToClipboard(@NonNull String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText(text, text));
        Toast.makeText(this, getString(R.string.device_tools_copied, text), Toast.LENGTH_SHORT).show();
    }

}
