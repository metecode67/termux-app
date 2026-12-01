package com.termux.app.device.bluetooth;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.app.device.CommandException;
import com.termux.app.device.PermissionRequestActivity;
import com.termux.shared.logger.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A GATT client connection to a BLE peripheral that outlives a single {@code nova} invocation.
 *
 * GATT allows a single outstanding operation per connection, so operations are serialized with
 * {@link #mOperationLock}. Each operation registers a {@link PendingOperation} that the matching
 * callback completes. Callbacks of operations abandoned after a timeout are ignored since they don't
 * match the kind and target of the current operation.
 */
@SuppressLint("MissingPermission") // Callers check permissions with DevicePermissions.
public final class GattConnection {

    private static final String LOG_TAG = "GattConnection";

    /** Receives notifications and indications of subscribed characteristics. */
    public interface NotificationListener {
        void onNotification(@NonNull BluetoothGattCharacteristic characteristic, @NonNull byte[] value);
        void onDisconnected(int status);
    }

    private static final class PendingOperation {
        final String kind;
        @Nullable final Object target;
        final CountDownLatch latch = new CountDownLatch(1);
        volatile int status = -1;
        volatile byte[] value;
        volatile int intValue;

        PendingOperation(String kind, @Nullable Object target) {
            this.kind = kind;
            this.target = target;
        }
    }

    @NonNull private final GattManager mManager;
    @NonNull private final BluetoothDevice mDevice;
    @NonNull private final Object mOperationLock = new Object();
    @NonNull private final List<NotificationListener> mListeners = new CopyOnWriteArrayList<>();
    /** Subscriber counts of characteristics with notifications enabled. */
    @NonNull private final Map<BluetoothGattCharacteristic, Integer> mSubscriptions = new HashMap<>();

    @Nullable private BluetoothGatt mGatt;
    @Nullable private volatile PendingOperation mPending;
    private volatile boolean mConnected;
    private volatile boolean mServicesDiscovered;
    private volatile int mMtu = 23;
    private final long mConnectedSince = SystemClock.elapsedRealtime();

    GattConnection(@NonNull GattManager manager, @NonNull BluetoothDevice device) {
        mManager = manager;
        mDevice = device;
    }

    @NonNull
    public String getAddress() {
        return mDevice.getAddress();
    }

    @Nullable
    public String getName() {
        try {
            return mDevice.getName();
        } catch (SecurityException e) {
            return null;
        }
    }

    public boolean isConnected() {
        return mConnected;
    }

    public int getMtu() {
        return mMtu;
    }

    public long getConnectedForMillis() {
        return SystemClock.elapsedRealtime() - mConnectedSince;
    }

    private final BluetoothGattCallback mCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                mConnected = true;
                complete("connect", null, status, null, 0);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                boolean wasConnected = mConnected;
                mConnected = false;
                // Fail whatever is pending, the connection is gone.
                PendingOperation pending = mPending;
                if (pending != null) {
                    pending.status = status == BluetoothGatt.GATT_SUCCESS ? BluetoothGatt.GATT_FAILURE : status;
                    pending.latch.countDown();
                }
                for (NotificationListener listener : mListeners) listener.onDisconnected(status);
                if (wasConnected) Logger.logDebug(LOG_TAG, "Disconnected from " + getAddress() + " with status " + status);
                mManager.onConnectionClosed(GattConnection.this);
                gatt.close();
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            mServicesDiscovered = status == BluetoothGatt.GATT_SUCCESS;
            complete("discover", null, status, null, 0);
        }

        @Override
        public void onCharacteristicRead(@NonNull BluetoothGatt gatt, @NonNull BluetoothGattCharacteristic characteristic,
                                         @NonNull byte[] value, int status) {
            if (Build.VERSION.SDK_INT >= 33) complete("read", characteristic, status, value, 0);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            if (Build.VERSION.SDK_INT < 33) complete("read", characteristic, status, copy(characteristic.getValue()), 0);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            complete("write", characteristic, status, null, 0);
        }

        @Override
        public void onCharacteristicChanged(@NonNull BluetoothGatt gatt, @NonNull BluetoothGattCharacteristic characteristic,
                                            @NonNull byte[] value) {
            if (Build.VERSION.SDK_INT >= 33) dispatchNotification(characteristic, value);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            if (Build.VERSION.SDK_INT < 33) dispatchNotification(characteristic, copy(characteristic.getValue()));
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
            complete("descriptor_write", descriptor, status, null, 0);
        }

        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) mMtu = mtu;
            complete("mtu", null, status, null, mtu);
        }

        @Override
        public void onReadRemoteRssi(BluetoothGatt gatt, int rssi, int status) {
            complete("rssi", null, status, null, rssi);
        }
    };

    private static byte[] copy(@Nullable byte[] value) {
        return value != null ? value.clone() : new byte[0];
    }

    private void complete(String kind, @Nullable Object target, int status, @Nullable byte[] value, int intValue) {
        PendingOperation pending = mPending;
        if (pending == null || !pending.kind.equals(kind)) return;
        if (pending.target != null && pending.target != target) return;
        pending.status = status;
        pending.value = value;
        pending.intValue = intValue;
        pending.latch.countDown();
    }

    private void dispatchNotification(@NonNull BluetoothGattCharacteristic characteristic, @NonNull byte[] value) {
        for (NotificationListener listener : mListeners) listener.onNotification(characteristic, value);
    }

    /** Run a GATT operation and wait for its callback. Must hold {@link #mOperationLock}. */
    @NonNull
    private PendingOperation execute(@NonNull String kind, @Nullable Object target, @NonNull Runnable start,
                                     long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness)
        throws CommandException {
        PendingOperation operation = new PendingOperation(kind, target);
        mPending = operation;
        try {
            start.run();
            long deadline = SystemClock.elapsedRealtime() + timeoutMillis;
            while (true) {
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0)
                    throw CommandException.timeout("Timed out waiting for " + kind.replace('_', ' ') + " on " + getAddress());
                if (operation.latch.await(Math.min(remaining, 500), TimeUnit.MILLISECONDS)) break;
                if (liveness != null) liveness.check();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CommandException(CommandException.EXIT_INTERRUPTED, "Interrupted");
        } finally {
            mPending = null;
        }
        if (operation.status != BluetoothGatt.GATT_SUCCESS) {
            throw CommandException.failure(kind.replace('_', ' ') + " failed on " + getAddress() + ": " +
                describeStatus(operation.status));
        }
        return operation;
    }

    /** Thrown from an operation start {@link Runnable} when the Android API refused to start it. */
    private static final class StartFailedException extends RuntimeException {
        StartFailedException(String message) {
            super(message);
        }
    }

    private PendingOperation executeChecked(@NonNull String kind, @Nullable Object target, @NonNull Runnable start,
                                            long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness)
        throws CommandException {
        try {
            return execute(kind, target, start, timeoutMillis, liveness);
        } catch (StartFailedException e) {
            throw CommandException.failure(e.getMessage());
        }
    }

    /** Connect and discover services. */
    void connect(@NonNull Context context, long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness)
        throws CommandException {
        synchronized (mOperationLock) {
            try {
                executeChecked("connect", null, () -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        mGatt = mDevice.connectGatt(context, false, mCallback, BluetoothDevice.TRANSPORT_LE);
                    } else {
                        mGatt = mDevice.connectGatt(context, false, mCallback);
                    }
                    if (mGatt == null) throw new StartFailedException("Could not start connection to " + getAddress());
                }, timeoutMillis, liveness);

                BluetoothGatt gatt = requireGatt();
                executeChecked("discover", null, () -> {
                    if (!gatt.discoverServices())
                        throw new StartFailedException("Could not start service discovery on " + getAddress());
                }, timeoutMillis, liveness);
            } catch (CommandException e) {
                close();
                throw e;
            }
        }
    }

    @NonNull
    private BluetoothGatt requireGatt() throws CommandException {
        BluetoothGatt gatt = mGatt;
        if (gatt == null || !mConnected) throw CommandException.failure("Not connected to " + getAddress());
        return gatt;
    }

    /** Disconnect and release the connection. */
    public void close() {
        BluetoothGatt gatt = mGatt;
        mGatt = null;
        mConnected = false;
        if (gatt != null) {
            try {
                gatt.disconnect();
                gatt.close();
            } catch (SecurityException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to close GATT connection", e);
            }
        }
        for (NotificationListener listener : mListeners) listener.onDisconnected(0);
        mListeners.clear();
        mManager.onConnectionClosed(this);
    }

    /** @return Services, characteristics and descriptors, for command output. */
    @NonNull
    public List<Map<String, Object>> describeServices() throws CommandException {
        List<Map<String, Object>> services = new ArrayList<>();
        for (BluetoothGattService service : requireGatt().getServices()) {
            Map<String, Object> serviceMap = new LinkedHashMap<>();
            serviceMap.put("uuid", BleUuids.format(service.getUuid()));
            serviceMap.put("name", BleUuids.name(service.getUuid()));
            List<Map<String, Object>> characteristics = new ArrayList<>();
            for (BluetoothGattCharacteristic characteristic : service.getCharacteristics()) {
                Map<String, Object> characteristicMap = new LinkedHashMap<>();
                characteristicMap.put("uuid", BleUuids.format(characteristic.getUuid()));
                characteristicMap.put("name", BleUuids.name(characteristic.getUuid()));
                characteristicMap.put("properties", describeProperties(characteristic.getProperties()));
                List<String> descriptors = new ArrayList<>();
                for (BluetoothGattDescriptor descriptor : characteristic.getDescriptors())
                    descriptors.add(BleUuids.describe(descriptor.getUuid()));
                characteristicMap.put("descriptors", descriptors);
                characteristics.add(characteristicMap);
            }
            serviceMap.put("characteristics", characteristics);
            services.add(serviceMap);
        }
        return services;
    }

    @NonNull
    public static List<String> describeProperties(int properties) {
        List<String> list = new ArrayList<>();
        if ((properties & BluetoothGattCharacteristic.PROPERTY_READ) != 0) list.add("read");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) list.add("write");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) list.add("write-no-response");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) list.add("notify");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) list.add("indicate");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE) != 0) list.add("signed-write");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_BROADCAST) != 0) list.add("broadcast");
        return list;
    }

    /**
     * Find a characteristic by UUID, optionally within a service.
     *
     * @throws CommandException if not found, or if the UUID exists in multiple services and no
     *                          service was given.
     */
    @NonNull
    public BluetoothGattCharacteristic findCharacteristic(@Nullable UUID serviceUuid, @NonNull UUID characteristicUuid)
        throws CommandException {
        List<BluetoothGattCharacteristic> matches = new ArrayList<>();
        for (BluetoothGattService service : requireGatt().getServices()) {
            if (serviceUuid != null && !service.getUuid().equals(serviceUuid)) continue;
            for (BluetoothGattCharacteristic characteristic : service.getCharacteristics())
                if (characteristic.getUuid().equals(characteristicUuid)) matches.add(characteristic);
        }
        if (matches.isEmpty())
            throw CommandException.failure("Characteristic " + BleUuids.describe(characteristicUuid) + " not found on " +
                getAddress() + (serviceUuid != null ? " in service " + BleUuids.format(serviceUuid) : "") +
                ". Run \"nova ble services " + getAddress() + "\" to list characteristics.");
        if (matches.size() > 1)
            throw CommandException.usage("Characteristic " + BleUuids.format(characteristicUuid) +
                " exists in multiple services, pass the service with --service");
        return matches.get(0);
    }

    @NonNull
    public byte[] read(@NonNull BluetoothGattCharacteristic characteristic, long timeoutMillis,
                       @Nullable PermissionRequestActivity.Liveness liveness) throws CommandException {
        if ((characteristic.getProperties() & BluetoothGattCharacteristic.PROPERTY_READ) == 0)
            throw CommandException.failure("Characteristic " + BleUuids.describe(characteristic.getUuid()) + " is not readable");
        synchronized (mOperationLock) {
            BluetoothGatt gatt = requireGatt();
            PendingOperation operation = executeChecked("read", characteristic, () -> {
                if (!gatt.readCharacteristic(characteristic))
                    throw new StartFailedException("Could not start read of " + BleUuids.describe(characteristic.getUuid()));
            }, timeoutMillis, liveness);
            return operation.value != null ? operation.value : new byte[0];
        }
    }

    @SuppressWarnings("deprecation")
    public void write(@NonNull BluetoothGattCharacteristic characteristic, @NonNull byte[] value, boolean withResponse,
                      long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness) throws CommandException {
        int properties = characteristic.getProperties();
        if ((properties & (BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) == 0)
            throw CommandException.failure("Characteristic " + BleUuids.describe(characteristic.getUuid()) + " is not writable");
        if (value.length > mMtu - 3)
            throw CommandException.usage("Value of " + value.length + " bytes is longer than the " + (mMtu - 3) +
                " bytes the current MTU allows. Increase it with \"nova ble mtu " + getAddress() + " 247\".");

        int writeType = withResponse ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
        synchronized (mOperationLock) {
            BluetoothGatt gatt = requireGatt();
            executeChecked("write", characteristic, () -> {
                boolean started;
                if (Build.VERSION.SDK_INT >= 33) {
                    started = gatt.writeCharacteristic(characteristic, value, writeType) == BluetoothStatusCodes.SUCCESS;
                } else {
                    characteristic.setWriteType(writeType);
                    characteristic.setValue(value);
                    started = gatt.writeCharacteristic(characteristic);
                }
                if (!started) throw new StartFailedException("Could not start write of " + BleUuids.describe(characteristic.getUuid()));
            }, timeoutMillis, liveness);
        }
    }

    /** Subscribe a listener to notifications of a characteristic, enabling them on the peripheral if needed. */
    public void subscribe(@NonNull BluetoothGattCharacteristic characteristic, @NonNull NotificationListener listener,
                          long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness) throws CommandException {
        int properties = characteristic.getProperties();
        boolean notify = (properties & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
        boolean indicate = (properties & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0;
        if (!notify && !indicate)
            throw CommandException.failure("Characteristic " + BleUuids.describe(characteristic.getUuid()) +
                " does not support notifications or indications");

        synchronized (mOperationLock) {
            Integer count = mSubscriptions.get(characteristic);
            if (count == null || count == 0) {
                setNotificationsEnabled(characteristic, true,
                    notify ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE,
                    timeoutMillis, liveness);
            }
            mSubscriptions.put(characteristic, count == null ? 1 : count + 1);
            mListeners.add(listener);
        }
    }

    /** Remove a listener, disabling notifications on the peripheral if it was the last subscriber. */
    public void unsubscribe(@NonNull BluetoothGattCharacteristic characteristic, @NonNull NotificationListener listener) {
        synchronized (mOperationLock) {
            mListeners.remove(listener);
            Integer count = mSubscriptions.get(characteristic);
            if (count == null) return;
            if (count > 1) {
                mSubscriptions.put(characteristic, count - 1);
                return;
            }
            mSubscriptions.remove(characteristic);
            if (!mConnected) return;
            try {
                setNotificationsEnabled(characteristic, false, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE, 5000, null);
            } catch (CommandException e) {
                Logger.logDebug(LOG_TAG, "Failed to disable notifications: " + e.getMessage());
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void setNotificationsEnabled(@NonNull BluetoothGattCharacteristic characteristic, boolean enable,
                                         @NonNull byte[] descriptorValue, long timeoutMillis,
                                         @Nullable PermissionRequestActivity.Liveness liveness) throws CommandException {
        BluetoothGatt gatt = requireGatt();
        if (!gatt.setCharacteristicNotification(characteristic, enable))
            throw CommandException.failure("Could not " + (enable ? "enable" : "disable") + " notifications for " +
                BleUuids.describe(characteristic.getUuid()));
        BluetoothGattDescriptor cccd = characteristic.getDescriptor(BleUuids.CCCD);
        if (cccd == null) return; // Some peripherals notify without a CCCD.
        executeChecked("descriptor_write", cccd, () -> {
            boolean started;
            if (Build.VERSION.SDK_INT >= 33) {
                started = gatt.writeDescriptor(cccd, descriptorValue) == BluetoothStatusCodes.SUCCESS;
            } else {
                cccd.setValue(descriptorValue);
                started = gatt.writeDescriptor(cccd);
            }
            if (!started) throw new StartFailedException("Could not write notification configuration");
        }, timeoutMillis, liveness);
    }

    public int requestMtu(int mtu, long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness)
        throws CommandException {
        synchronized (mOperationLock) {
            BluetoothGatt gatt = requireGatt();
            return executeChecked("mtu", null, () -> {
                if (!gatt.requestMtu(mtu)) throw new StartFailedException("Could not request MTU " + mtu);
            }, timeoutMillis, liveness).intValue;
        }
    }

    public int readRssi(long timeoutMillis, @Nullable PermissionRequestActivity.Liveness liveness) throws CommandException {
        synchronized (mOperationLock) {
            BluetoothGatt gatt = requireGatt();
            return executeChecked("rssi", null, () -> {
                if (!gatt.readRemoteRssi()) throw new StartFailedException("Could not read RSSI");
            }, timeoutMillis, liveness).intValue;
        }
    }

    public boolean requestConnectionPriority(int priority) throws CommandException {
        return requireGatt().requestConnectionPriority(priority);
    }

    public boolean areServicesDiscovered() {
        return mServicesDiscovered;
    }

    @NonNull
    public static String describeStatus(int status) {
        switch (status) {
            case BluetoothGatt.GATT_SUCCESS: return "success";
            case BluetoothGatt.GATT_READ_NOT_PERMITTED: return "read not permitted (2)";
            case BluetoothGatt.GATT_WRITE_NOT_PERMITTED: return "write not permitted (3)";
            case BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION: return "insufficient authentication, pair the device first (5)";
            case BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED: return "request not supported (6)";
            case BluetoothGatt.GATT_INVALID_OFFSET: return "invalid offset (7)";
            case 8: return "connection timed out, is the device in range? (8)";
            case BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH: return "invalid value length (13)";
            case BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION: return "insufficient encryption, pair the device first (15)";
            case 19: return "disconnected by the device (19)";
            case 22: return "disconnected by this phone (22)";
            case 62: return "connection could not be established (62)";
            case 133: return "generic GATT error, the device may be out of range or busy, try again (133)";
            case BluetoothGatt.GATT_CONNECTION_CONGESTED: return "connection congested (143)";
            case BluetoothGatt.GATT_FAILURE: return "failure (257)";
            default: return "status " + status;
        }
    }

}
