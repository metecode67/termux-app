package com.termux.app.device.bluetooth;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.app.device.CommandException;
import com.termux.app.device.PermissionRequestActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps GATT connections open across {@code nova} invocations, keyed by device address. */
public final class GattManager {

    private static final GattManager INSTANCE = new GattManager();

    @NonNull private final Map<String, GattConnection> mConnections = new ConcurrentHashMap<>();

    private GattManager() {}

    @NonNull
    public static GattManager get() {
        return INSTANCE;
    }

    /**
     * Normalize and validate a device address like {@code aa:bb:cc:dd:ee:ff}.
     *
     * @throws CommandException if the address is invalid.
     */
    @NonNull
    public static String normalizeAddress(@NonNull String address) throws CommandException {
        String normalized = address.trim().toUpperCase(Locale.ROOT).replace('-', ':');
        if (!BluetoothAdapter.checkBluetoothAddress(normalized))
            throw CommandException.usage("Invalid Bluetooth address \"" + address + "\", expected the form AA:BB:CC:DD:EE:FF");
        return normalized;
    }

    @Nullable
    public GattConnection getConnection(@NonNull String address) {
        GattConnection connection = mConnections.get(address);
        return connection != null && connection.isConnected() ? connection : null;
    }

    /** Get an existing connection, or connect and discover services. */
    @NonNull
    public GattConnection connect(@NonNull Context context, @NonNull BluetoothAdapter adapter, @NonNull String address,
                                  long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness)
        throws CommandException {
        GattConnection existing = getConnection(address);
        if (existing != null) return existing;

        BluetoothDevice device = adapter.getRemoteDevice(address);
        GattConnection connection = new GattConnection(this, device);
        mConnections.put(address, connection);
        connection.connect(context, timeoutMillis, liveness);
        return connection;
    }

    /** @return {@code true} if a connection existed. */
    public boolean disconnect(@NonNull String address) {
        GattConnection connection = mConnections.remove(address);
        if (connection == null) return false;
        connection.close();
        return true;
    }

    public void disconnectAll() {
        for (GattConnection connection : getConnections()) connection.close();
        mConnections.clear();
    }

    @NonNull
    public List<GattConnection> getConnections() {
        return new ArrayList<>(mConnections.values());
    }

    void onConnectionClosed(@NonNull GattConnection connection) {
        mConnections.remove(connection.getAddress(), connection);
    }

}
