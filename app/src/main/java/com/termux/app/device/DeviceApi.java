package com.termux.app.device;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import androidx.annotation.NonNull;

import com.termux.app.device.bluetooth.BleCommands;
import com.termux.app.device.bluetooth.BluetoothCommands;
import com.termux.app.device.net.NetworkCommands;
import com.termux.app.device.net.WifiCommands;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.Arrays;

/**
 * Built-in device API: Bluetooth, BLE, Wi-Fi and network control for the terminal, without a
 * separate plugin app.
 *
 * The {@link DeviceApiServer} runs in the app process. The {@code nova} native client is packaged
 * in the APK as {@link #CLI_LIBRARY_NAME} (so Android extracts it as an executable) and linked into
 * {@code $PREFIX/bin} by {@link #installCli(Context)}.
 */
public final class DeviceApi {

    private static final String LOG_TAG = "DeviceApi";

    /** Name of the command line client in {@code $PREFIX/bin}. */
    public static final String CLI_NAME = "nova";

    /** File name of the client in the app's native library directory. */
    public static final String CLI_LIBRARY_NAME = "libnova.so";

    /**
     * Path of the server socket.
     *
     * IMPORTANT: Must be kept in sync with DEFAULT_SOCKET_PATH in app/src/main/cli/Android.mk,
     * which is verified by DeviceApiProtocolTest.
     */
    public static final String SOCKET_PATH = TermuxConstants.TERMUX_APP.APPS_DIR_PATH + "/device-api/device.sock";

    private DeviceApi() {}

    /** Start the server and make sure the client is linked into {@code $PREFIX/bin}. */
    public static void init(@NonNull Context context) {
        DeviceApiServer.start(context, createRouter());
        installCli(context);
    }

    @NonNull
    public static CommandRouter createRouter() {
        return new CommandRouter(Arrays.asList(
            new BluetoothCommands(),
            new BleCommands(),
            new WifiCommands(),
            new NetworkCommands(),
            new PermissionCommands()
        ));
    }

    /**
     * Link {@code $PREFIX/bin/nova} to the client in the native library directory. The directory
     * changes on every app update, so this runs at every app start and after bootstrap install.
     * Only a missing link or a link created by a previous app version is replaced, never a file or
     * link the user or a package created.
     */
    public static void installCli(@NonNull Context context) {
        File binDir = new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH);
        if (!binDir.isDirectory()) return; // Bootstrap not installed yet.

        String target = context.getApplicationInfo().nativeLibraryDir + "/" + CLI_LIBRARY_NAME;
        if (!new File(target).isFile()) {
            Logger.logWarn(LOG_TAG, "Not linking " + CLI_NAME + " since client is missing at \"" + target + "\"");
            return;
        }

        String linkPath = new File(binDir, CLI_NAME).getAbsolutePath();
        try {
            String existingTarget = readLinkOrNull(linkPath);
            if (target.equals(existingTarget)) return;
            if (existingTarget != null) {
                if (!existingTarget.endsWith("/" + CLI_LIBRARY_NAME)) {
                    Logger.logWarn(LOG_TAG, "Not replacing \"" + linkPath + "\" since it points to \"" + existingTarget + "\"");
                    return;
                }
                Os.remove(linkPath);
            }
            Os.symlink(target, linkPath);
            Logger.logDebug(LOG_TAG, "Linked \"" + linkPath + "\" to \"" + target + "\"");
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.EINVAL) {
                Logger.logWarn(LOG_TAG, "Not replacing \"" + linkPath + "\" since it is not a symlink");
            } else {
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to link \"" + linkPath + "\"", e);
            }
        }
    }

    /** @return The symlink target, or {@code null} if nothing exists at the path. */
    private static String readLinkOrNull(@NonNull String path) throws ErrnoException {
        try {
            return Os.readlink(path);
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT) return null;
            throw e;
        }
    }

}
