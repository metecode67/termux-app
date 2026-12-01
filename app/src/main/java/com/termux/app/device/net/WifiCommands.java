package com.termux.app.device.net;

import android.net.wifi.ScanResult;

import androidx.annotation.NonNull;

import com.termux.app.device.Args;
import com.termux.app.device.CommandContext;
import com.termux.app.device.CommandException;
import com.termux.app.device.CommandGroup;
import com.termux.app.device.DeviceApi;
import com.termux.app.device.DevicePermissions;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code nova wifi}: Wi-Fi state, scanning and connections. */
public final class WifiCommands implements CommandGroup {

    @NonNull @Override public String name() { return "wifi"; }

    @NonNull @Override public String summary() { return "Wi-Fi status, scan, on/off, connect and disconnect"; }

    @NonNull
    @Override
    public String help() {
        String cli = DeviceApi.CLI_NAME;
        return "Usage: " + cli + " wifi <command> [options]\n\n" +
            "Commands:\n" +
            "  info                          Show Wi-Fi state and the current connection\n" +
            "  scan                          Scan for networks, strongest first\n" +
            "      --unique                  Show only the strongest access point per network name\n" +
            "  on | off                      Turn Wi-Fi on or off\n" +
            "  connect <SSID> [PASSWORD]     Connect to a network (omit password for open networks)\n" +
            "      --hidden                  The network does not broadcast its name\n" +
            "      --timeout SECONDS         How long to wait for the connection (default 20)\n" +
            "  disconnect                    Disconnect from the current network\n\n" +
            "Showing network names needs location permission and location services on.\n" +
            "Android allows 4 scans per 2 minutes; throttled scans return the previous results.\n";
    }

    @Override
    public void run(@NonNull CommandContext ctx, @NonNull List<String> rawArgs) throws CommandException {
        String command = rawArgs.get(0);
        Args args = Args.parse(rawArgs.subList(1, rawArgs.size()), Args.names("timeout"), Args.aliases("t", "timeout"));
        WifiController wifi = WifiController.create(ctx.context);

        switch (command) {
            case "info": case "status": {
                DevicePermissions.ensure(ctx, DevicePermissions.wifiScan(), "reading the Wi-Fi network name");
                Map<String, Object> info = wifi.getInfo();
                ctx.emit(info);
                if (!ctx.json && Boolean.TRUE.equals(info.get("connected")) && info.get("ssid") == null)
                    ctx.info("Network name hidden by Android, turn on location services to see it.");
                break;
            }
            case "scan":
                scan(ctx, wifi, args.flag("unique"));
                break;
            case "on": case "enable":
                setEnabled(ctx, wifi, true);
                break;
            case "off": case "disable":
                setEnabled(ctx, wifi, false);
                break;
            case "connect": {
                String ssid = args.requirePositional(0, "ssid");
                String password = args.positional(1);
                long timeout = args.durationMillisOption("timeout", 20_000, 120_000);
                WifiController.ConnectOutcome outcome = wifi.connect(ssid, password, args.flag("hidden"), timeout, ctx::ensureConnected);
                switch (outcome) {
                    case CONNECTED:
                        ctx.info("Connected to \"" + ssid + "\".");
                        break;
                    case SUGGESTED:
                        ctx.info("Android only allows suggesting networks here. \"" + ssid + "\" was suggested; " +
                            "approve the notification and Android connects when it is in range.");
                        break;
                    default:
                        throw CommandException.timeout("Asked Android to connect to \"" + ssid + "\" but the connection " +
                            "was not confirmed in time. Check \"" + DeviceApi.CLI_NAME + " wifi info\" and the password.");
                }
                break;
            }
            case "disconnect":
                if (!wifi.disconnect()) throw CommandException.failure("Android refused to disconnect");
                ctx.info("Disconnected.");
                break;
            default:
                throw CommandException.usage("Unknown wifi command \"" + command + "\"");
        }
    }

    private void setEnabled(@NonNull CommandContext ctx, @NonNull WifiController wifi, boolean enable) throws CommandException {
        if (wifi.isEnabled() == enable) {
            ctx.info("Wi-Fi is already " + (enable ? "on" : "off") + ".");
            return;
        }
        boolean direct = wifi.setEnabled(enable);
        if (!direct) ctx.info("Android does not allow changing Wi-Fi directly here, opened the Wi-Fi panel.");
        if (!wifi.awaitEnabled(enable, direct ? 10_000 : DevicePermissions.PROMPT_TIMEOUT_MS, ctx::ensureConnected))
            throw CommandException.timeout("Wi-Fi did not turn " + (enable ? "on" : "off") + " in time");
        ctx.info("Wi-Fi is " + (enable ? "on" : "off") + ".");
    }

    private void scan(@NonNull CommandContext ctx, @NonNull WifiController wifi, boolean unique) throws CommandException {
        DevicePermissions.ensure(ctx, DevicePermissions.wifiScan(), "Wi-Fi scanning");
        if (!DevicePermissions.isLocationEnabled(ctx.context))
            ctx.info("Warning: location services are off, Android may return no networks.");
        if (!ctx.json) ctx.info("Scanning...");

        WifiController.ScanOutcome outcome = wifi.scan(15_000, ctx::ensureConnected);
        if (!outcome.fresh && !ctx.json)
            ctx.info("Android throttled the scan, showing the most recent results.");

        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();
        for (ScanResult result : outcome.results) {
            Map<String, Object> row = WifiController.describe(result);
            if (unique) {
                String name = String.valueOf(row.get("ssid"));
                if (row.get("ssid") != null && !seenNames.add(name)) continue;
            }
            if (row.get("ssid") == null) row.put("ssid", ctx.json ? null : "(hidden)");
            rows.add(row);
        }
        ctx.emitTable(rows, new String[]{"bssid", "rssi", "channel", "band", "security", "ssid"},
            new String[]{"BSSID", "RSSI", "CH", "BAND", "SECURITY", "SSID"}, "No networks found.");
    }

}
