package com.termux.app.device.net;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSuggestion;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.app.device.CommandException;
import com.termux.app.device.PermissionRequestActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Wi-Fi state, scanning and connection management, shared by {@code nova wifi} and the Device
 * Tools screen. Blocking methods must not be called on the main thread.
 *
 * Several of the APIs used are deprecated because Android restricts them for apps targeting newer
 * SDKs. This app targets an older SDK so they still work, and fallbacks open the system UI.
 */
@SuppressLint("MissingPermission") // Permissions are checked by callers.
@SuppressWarnings("deprecation")
public final class WifiController {

    private static final String UNKNOWN_SSID = "<unknown ssid>";

    @NonNull private final Context mContext;
    @NonNull private final WifiManager mWifiManager;
    @Nullable private final ConnectivityManager mConnectivityManager;

    private WifiController(@NonNull Context context, @NonNull WifiManager wifiManager) {
        mContext = context.getApplicationContext();
        mWifiManager = wifiManager;
        mConnectivityManager = (ConnectivityManager) mContext.getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    /** @throws CommandException if the device has no Wi-Fi. */
    @NonNull
    public static WifiController create(@NonNull Context context) throws CommandException {
        WifiManager wifiManager = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifiManager == null) throw CommandException.unavailable("This device does not have Wi-Fi");
        return new WifiController(context, wifiManager);
    }

    public boolean isEnabled() {
        return mWifiManager.isWifiEnabled();
    }

    public void requireEnabled() throws CommandException {
        if (!isEnabled()) throw CommandException.unavailable("Wi-Fi is off, turn it on with \"nova wifi on\"");
    }

    /** @return {@code true} if the state was changed directly, {@code false} if system UI was opened instead. */
    public boolean setEnabled(boolean enable) {
        boolean changed;
        try {
            changed = mWifiManager.setWifiEnabled(enable);
        } catch (SecurityException e) {
            changed = false;
        }
        if (!changed) openWifiSettings();
        return changed;
    }

    public void openWifiSettings() {
        Intent intent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ?
            new Intent(Settings.Panel.ACTION_WIFI) : new Intent(Settings.ACTION_WIFI_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        mContext.startActivity(intent);
    }

    /** Wait until Wi-Fi reaches the wanted state. */
    public boolean awaitEnabled(boolean enabled, long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness)
        throws CommandException {
        long deadline = SystemClock.elapsedRealtime() + timeoutMillis;
        while (isEnabled() != enabled) {
            if (SystemClock.elapsedRealtime() > deadline) return false;
            SystemClock.sleep(250);
            if (liveness != null) liveness.check();
        }
        return true;
    }

    /** Current Wi-Fi state and connection details. */
    @NonNull
    public Map<String, Object> getInfo() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("enabled", isEnabled());
        WifiInfo info = mWifiManager.getConnectionInfo();
        boolean connected = info != null && info.getNetworkId() != -1 && info.getSupplicantState() == SupplicantState.COMPLETED;
        map.put("connected", connected);
        if (info == null || !connected) {
            if (info != null) map.put("supplicant_state", info.getSupplicantState().toString().toLowerCase(Locale.ROOT));
            return map;
        }

        String ssid = unquote(info.getSSID());
        map.put("ssid", UNKNOWN_SSID.equals(ssid) ? null : ssid);
        String bssid = info.getBSSID();
        map.put("bssid", bssid == null || bssid.equals("02:00:00:00:00:00") ? null : bssid);
        map.put("rssi", info.getRssi());
        map.put("signal", signalBars(info.getRssi()) + "/4");
        map.put("link_speed_mbps", info.getLinkSpeed());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            map.put("tx_link_speed_mbps", info.getTxLinkSpeedMbps());
            map.put("rx_link_speed_mbps", info.getRxLinkSpeedMbps());
        }
        int frequency = info.getFrequency();
        map.put("frequency_mhz", frequency);
        map.put("band", band(frequency));
        map.put("channel", channel(frequency));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) map.put("standard", describeStandard(info.getWifiStandard()));
        map.put("hidden_ssid", info.getHiddenSSID());
        map.put("network_id", info.getNetworkId());

        Network network = findWifiNetwork();
        if (network != null && mConnectivityManager != null) {
            LinkProperties linkProperties = mConnectivityManager.getLinkProperties(network);
            if (linkProperties != null) map.putAll(NetworkCommands.describeLinkProperties(linkProperties));
            NetworkCapabilities capabilities = mConnectivityManager.getNetworkCapabilities(network);
            if (capabilities != null) {
                map.put("internet", capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                    map.put("validated", capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
                map.put("metered", !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            }
        }
        return map;
    }

    @Nullable
    private Network findWifiNetwork() {
        if (mConnectivityManager == null) return null;
        for (Network network : mConnectivityManager.getAllNetworks()) {
            NetworkCapabilities capabilities = mConnectivityManager.getNetworkCapabilities(network);
            if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return network;
        }
        return null;
    }

    /** Result of {@link #scan}. */
    public static final class ScanOutcome {
        @NonNull public final List<ScanResult> results;
        /** {@code false} if Android throttled the scan and the results are from an earlier scan. */
        public final boolean fresh;

        ScanOutcome(@NonNull List<ScanResult> results, boolean fresh) {
            this.results = results;
            this.fresh = fresh;
        }
    }

    /** Scan and wait for results, sorted by signal strength. */
    @NonNull
    public ScanOutcome scan(long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness) throws CommandException {
        requireEnabled();
        CountDownLatch done = new CountDownLatch(1);
        boolean[] updated = {false};
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                updated[0] = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                    intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false);
                done.countDown();
            }
        };
        ContextCompat.registerReceiver(mContext, receiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED);
        boolean fresh = false;
        try {
            if (mWifiManager.startScan()) {
                long deadline = SystemClock.elapsedRealtime() + timeoutMillis;
                while (SystemClock.elapsedRealtime() < deadline) {
                    if (done.await(500, TimeUnit.MILLISECONDS)) {
                        fresh = updated[0];
                        break;
                    }
                    if (liveness != null) liveness.check();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            mContext.unregisterReceiver(receiver);
        }

        List<ScanResult> results = new ArrayList<>(mWifiManager.getScanResults());
        Collections.sort(results, (a, b) -> Integer.compare(b.level, a.level));
        return new ScanOutcome(results, fresh);
    }

    @NonNull
    public static Map<String, Object> describe(@NonNull ScanResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ssid", result.SSID == null || result.SSID.isEmpty() ? null : result.SSID);
        map.put("bssid", result.BSSID);
        map.put("rssi", result.level);
        map.put("signal", signalBars(result.level) + "/4");
        map.put("frequency_mhz", result.frequency);
        map.put("band", band(result.frequency));
        map.put("channel", channel(result.frequency));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) map.put("width_mhz", channelWidth(result.channelWidth));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) map.put("standard", describeStandard(result.getWifiStandard()));
        map.put("security", security(result.capabilities));
        map.put("capabilities", result.capabilities);
        map.put("age_seconds", Math.max(0, (SystemClock.elapsedRealtime() * 1000 - result.timestamp) / 1_000_000));
        return map;
    }

    /** Summarize the security of a network from its capabilities, like {@code WPA2/WPA3}. */
    @NonNull
    public static String security(@Nullable String capabilities) {
        if (capabilities == null) return "Open";
        Set<String> types = new LinkedHashSet<>();
        boolean enterprise = capabilities.contains("EAP");
        if (capabilities.contains("WEP")) types.add("WEP");
        if (capabilities.contains("WPA-")) types.add("WPA");
        if (capabilities.contains("WPA2") || capabilities.contains("RSN-PSK") || capabilities.contains("RSN-EAP")) types.add("WPA2");
        if (capabilities.contains("SAE") || capabilities.contains("EAP_SUITE_B")) types.add("WPA3");
        if (capabilities.contains("OWE")) types.add("OWE");
        if (types.isEmpty()) return "Open";
        StringBuilder sb = new StringBuilder();
        for (String type : types) {
            if (sb.length() > 0) sb.append('/');
            sb.append(type);
        }
        if (enterprise) sb.append(" Enterprise");
        return sb.toString();
    }

    /** Signal strength as 0-4 bars, like the status bar. */
    public static int signalBars(int rssi) {
        if (rssi <= -100) return 0;
        if (rssi >= -55) return 4;
        return (int) ((rssi + 100) * 4 / 45.0);
    }

    @NonNull
    public static String band(int frequencyMhz) {
        if (frequencyMhz >= 2400 && frequencyMhz < 2500) return "2.4 GHz";
        if (frequencyMhz >= 4900 && frequencyMhz < 5900) return "5 GHz";
        if (frequencyMhz >= 5925 && frequencyMhz < 7125) return "6 GHz";
        if (frequencyMhz >= 58000) return "60 GHz";
        return frequencyMhz > 0 ? frequencyMhz + " MHz" : "unknown";
    }

    public static int channel(int frequencyMhz) {
        if (frequencyMhz == 2484) return 14;
        if (frequencyMhz >= 2412 && frequencyMhz < 2484) return (frequencyMhz - 2407) / 5;
        if (frequencyMhz >= 5160 && frequencyMhz <= 5885) return (frequencyMhz - 5000) / 5;
        if (frequencyMhz == 5935) return 2;
        if (frequencyMhz >= 5955 && frequencyMhz <= 7115) return (frequencyMhz - 5950) / 5;
        return 0;
    }

    private static int channelWidth(int width) {
        switch (width) {
            case ScanResult.CHANNEL_WIDTH_20MHZ: return 20;
            case ScanResult.CHANNEL_WIDTH_40MHZ: return 40;
            case ScanResult.CHANNEL_WIDTH_80MHZ: return 80;
            case ScanResult.CHANNEL_WIDTH_160MHZ: case ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ: return 160;
            case 5: return 320; // CHANNEL_WIDTH_320MHZ
            default: return 0;
        }
    }

    @NonNull
    private static String describeStandard(int standard) {
        switch (standard) {
            case 1: return "802.11a/b/g";  // WIFI_STANDARD_LEGACY
            case 4: return "Wi-Fi 4 (802.11n)";
            case 5: return "Wi-Fi 5 (802.11ac)";
            case 6: return "Wi-Fi 6 (802.11ax)";
            case 7: return "802.11ad";
            case 8: return "Wi-Fi 7 (802.11be)";
            default: return "unknown";
        }
    }

    @NonNull
    static String unquote(@Nullable String ssid) {
        if (ssid == null) return UNKNOWN_SSID;
        if (ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) return ssid.substring(1, ssid.length() - 1);
        return ssid;
    }

    @NonNull
    private static String quote(@NonNull String value) {
        return "\"" + value + "\"";
    }

    /** Result of {@link #connect}. */
    public enum ConnectOutcome {
        /** Connected, confirmed by the supplicant. */
        CONNECTED,
        /** Network was added and Android was asked to connect, but it has not confirmed yet. */
        REQUESTED,
        /** Android 10+ refused to add the network directly, it was suggested to the system instead. */
        SUGGESTED
    }

    /**
     * Connect to a network.
     *
     * @param password The password, or null for an open network.
     */
    @NonNull
    public ConnectOutcome connect(@NonNull String ssid, @Nullable String password, boolean hidden, long timeoutMillis,
                                  @Nullable PermissionRequestActivity.Liveness liveness) throws CommandException {
        requireEnabled();
        String security = securityOf(ssid, password);

        WifiConfiguration config = new WifiConfiguration();
        config.SSID = quote(ssid);
        config.hiddenSSID = hidden;
        switch (security) {
            case "open":
                config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
                break;
            case "wep":
                config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
                config.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN);
                config.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.SHARED);
                //noinspection ConstantConditions
                config.wepKeys[0] = isHexWepKey(password) ? password : quote(password);
                config.wepTxKeyIndex = 0;
                break;
            case "sae":
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
                    throw CommandException.unavailable("\"" + ssid + "\" only supports WPA3, which needs Android 10 or newer");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) config.setSecurityParams(WifiConfiguration.SECURITY_TYPE_SAE);
                else config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.SAE);
                config.preSharedKey = quote(password);
                break;
            default:
                config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK);
                config.preSharedKey = quote(password);
        }

        int networkId = mWifiManager.addNetwork(config);
        if (networkId == -1) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                suggest(ssid, password, security, hidden);
                return ConnectOutcome.SUGGESTED;
            }
            throw CommandException.failure("Android refused to add network \"" + ssid + "\"");
        }

        mWifiManager.disconnect();
        if (!mWifiManager.enableNetwork(networkId, true))
            throw CommandException.failure("Android refused to connect to \"" + ssid + "\"");
        mWifiManager.reconnect();

        long deadline = SystemClock.elapsedRealtime() + timeoutMillis;
        while (SystemClock.elapsedRealtime() < deadline) {
            WifiInfo info = mWifiManager.getConnectionInfo();
            if (info != null && info.getNetworkId() == networkId && info.getSupplicantState() == SupplicantState.COMPLETED)
                return ConnectOutcome.CONNECTED;
            SystemClock.sleep(250);
            if (liveness != null) liveness.check();
        }
        return ConnectOutcome.REQUESTED;
    }

    @NonNull
    private String securityOf(@NonNull String ssid, @Nullable String password) {
        if (password == null || password.isEmpty()) return "open";
        for (ScanResult result : mWifiManager.getScanResults()) {
            if (!ssid.equals(result.SSID)) continue;
            String capabilities = result.capabilities == null ? "" : result.capabilities;
            if (capabilities.contains("WEP")) return "wep";
            // Prefer WPA2 for transition mode networks since every device supports it.
            if (capabilities.contains("SAE") && !capabilities.contains("PSK")) return "sae";
            return "psk";
        }
        return "psk";
    }

    private static boolean isHexWepKey(@NonNull String key) {
        return (key.length() == 10 || key.length() == 26 || key.length() == 58) && key.matches("[0-9a-fA-F]+");
    }

    private void suggest(@NonNull String ssid, @Nullable String password, @NonNull String security, boolean hidden)
        throws CommandException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        WifiNetworkSuggestion.Builder builder = new WifiNetworkSuggestion.Builder().setSsid(ssid).setIsHiddenSsid(hidden);
        if (password != null && !password.isEmpty()) {
            if (security.equals("sae")) builder.setWpa3Passphrase(password);
            else builder.setWpa2Passphrase(password);
        }
        int status = mWifiManager.addNetworkSuggestions(Collections.singletonList(builder.build()));
        if (status != WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS &&
            status != WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE)
            throw CommandException.failure("Android refused the network suggestion for \"" + ssid + "\" (status " + status + ")");
    }

    /** @return {@code false} if Android refused to disconnect. */
    public boolean disconnect() {
        return mWifiManager.disconnect();
    }

}
