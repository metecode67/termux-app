package com.termux.app.device.net;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.ProxyInfo;
import android.net.RouteInfo;
import android.os.Build;

import androidx.annotation.NonNull;

import com.termux.app.device.CommandContext;
import com.termux.app.device.CommandException;
import com.termux.app.device.CommandGroup;
import com.termux.app.device.DeviceApi;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code nova net}: active network, addresses, DNS and interfaces. */
public final class NetworkCommands implements CommandGroup {

    @NonNull @Override public String name() { return "net"; }

    @NonNull @Override public String summary() { return "Active network, IP addresses, DNS and interfaces"; }

    @NonNull
    @Override
    public String help() {
        String cli = DeviceApi.CLI_NAME;
        return "Usage: " + cli + " net <command>\n\n" +
            "Commands:\n" +
            "  info         Show the active network: type, addresses, gateway, DNS and proxy\n" +
            "  interfaces   List network interfaces and their addresses\n";
    }

    @Override
    public void run(@NonNull CommandContext ctx, @NonNull List<String> args) throws CommandException {
        String command = args.get(0);
        switch (command) {
            case "info": case "status":
                info(ctx);
                break;
            case "interfaces": case "if":
                interfaces(ctx);
                break;
            default:
                throw CommandException.usage("Unknown net command \"" + command + "\"");
        }
    }

    @SuppressWarnings("deprecation")
    private void info(@NonNull CommandContext ctx) throws CommandException {
        ConnectivityManager cm = (ConnectivityManager) ctx.context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) throw CommandException.unavailable("Connectivity service is not available");

        Map<String, Object> result = new LinkedHashMap<>();
        Network active = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? cm.getActiveNetwork() : null;
        if (active == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            result.put("connected", false);
            ctx.emit(result);
            return;
        }

        List<Map<String, Object>> networks = new ArrayList<>();
        for (Network network : cm.getAllNetworks()) {
            NetworkCapabilities capabilities = cm.getNetworkCapabilities(network);
            LinkProperties linkProperties = cm.getLinkProperties(network);
            if (capabilities == null || linkProperties == null) continue;

            Map<String, Object> map = new LinkedHashMap<>();
            map.put("type", describeTransports(capabilities));
            map.put("active", network.equals(active));
            map.put("internet", capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                map.put("validated", capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            map.put("metered", !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                map.put("roaming", !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING));
            map.put("downstream_kbps", capabilities.getLinkDownstreamBandwidthKbps());
            map.put("upstream_kbps", capabilities.getLinkUpstreamBandwidthKbps());
            map.putAll(describeLinkProperties(linkProperties));
            networks.add(map);
        }
        // Active network first.
        Collections.sort(networks, (a, b) -> Boolean.compare((Boolean) b.get("active"), (Boolean) a.get("active")));
        result.put("connected", !networks.isEmpty());
        result.put("networks", networks);
        ctx.emit(result);
    }

    @NonNull
    private static String describeTransports(@NonNull NetworkCapabilities capabilities) {
        List<String> types = new ArrayList<>();
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) types.add("wifi");
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) types.add("cellular");
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) types.add("ethernet");
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) types.add("bluetooth");
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) types.add("vpn");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE))
            types.add("wifi-aware");
        if (types.isEmpty()) return "other";
        StringBuilder sb = new StringBuilder();
        for (String type : types) {
            if (sb.length() > 0) sb.append('+');
            sb.append(type);
        }
        return sb.toString();
    }

    /** Addresses, gateway, DNS, proxy and MTU of a network. */
    @NonNull
    public static Map<String, Object> describeLinkProperties(@NonNull LinkProperties linkProperties) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("interface", linkProperties.getInterfaceName());
        List<String> addresses = new ArrayList<>();
        for (LinkAddress address : linkProperties.getLinkAddresses()) addresses.add(address.toString());
        map.put("addresses", addresses);

        List<String> gateways = new ArrayList<>();
        for (RouteInfo route : linkProperties.getRoutes()) {
            if (route.isDefaultRoute() && route.getGateway() != null && !route.getGateway().isAnyLocalAddress())
                gateways.add(route.getGateway().getHostAddress());
        }
        map.put("gateways", gateways);

        List<String> dns = new ArrayList<>();
        for (InetAddress server : linkProperties.getDnsServers()) dns.add(server.getHostAddress());
        map.put("dns", dns);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            map.put("private_dns", linkProperties.isPrivateDnsActive() ?
                (linkProperties.getPrivateDnsServerName() != null ? linkProperties.getPrivateDnsServerName() : "automatic") : "off");
        }
        map.put("domains", linkProperties.getDomains());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && linkProperties.getMtu() > 0) map.put("mtu", linkProperties.getMtu());
        ProxyInfo proxy = linkProperties.getHttpProxy();
        if (proxy != null) map.put("http_proxy", proxy.getHost() + ":" + proxy.getPort());
        return map;
    }

    private void interfaces(@NonNull CommandContext ctx) throws CommandException {
        List<Map<String, Object>> rows = new ArrayList<>();
        try {
            for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", networkInterface.getName());
                row.put("up", networkInterface.isUp());
                row.put("loopback", networkInterface.isLoopback());
                row.put("mtu", networkInterface.getMTU());
                List<String> ipv4 = new ArrayList<>();
                List<String> ipv6 = new ArrayList<>();
                for (InterfaceAddress address : networkInterface.getInterfaceAddresses()) {
                    String text = address.getAddress().getHostAddress();
                    int percent = text.indexOf('%');
                    if (percent >= 0) text = text.substring(0, percent);
                    text += "/" + address.getNetworkPrefixLength();
                    if (address.getAddress() instanceof Inet4Address) ipv4.add(text); else ipv6.add(text);
                }
                row.put("ipv4", ipv4);
                row.put("ipv6", ipv6);
                rows.add(row);
            }
        } catch (SocketException | NullPointerException e) {
            throw CommandException.failure("Could not list network interfaces: " + e.getMessage());
        }
        Collections.sort(rows, (a, b) -> {
            int up = Boolean.compare((Boolean) b.get("up"), (Boolean) a.get("up"));
            return up != 0 ? up : String.valueOf(a.get("name")).compareTo(String.valueOf(b.get("name")));
        });
        ctx.emitTable(rows, new String[]{"name", "up", "mtu", "ipv4", "ipv6"},
            new String[]{"NAME", "UP", "MTU", "IPV4", "IPV6"}, "No network interfaces.");
    }

}
