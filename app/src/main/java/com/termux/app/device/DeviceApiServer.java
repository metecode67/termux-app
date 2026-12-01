package com.termux.app.device;

import android.annotation.SuppressLint;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.shared.errors.Error;
import com.termux.shared.logger.Logger;
import com.termux.shared.net.socket.local.LocalClientSocket;
import com.termux.shared.net.socket.local.LocalSocketManager;
import com.termux.shared.net.socket.local.LocalSocketManagerClientBase;
import com.termux.shared.net.socket.local.LocalSocketRunConfig;

import java.io.ByteArrayOutputStream;

/**
 * Unix socket server in the app process that runs {@code nova} device commands sent by the
 * command line client. Built on {@link LocalSocketManager}, which only accepts clients running as
 * the app's own user (the terminal shell) or root, so other apps can't control the device radios.
 *
 * Each client is served on its own thread, so long running commands like scans don't block others.
 */
public final class DeviceApiServer {

    private static final String LOG_TAG = "DeviceApiServer";
    private static final String TITLE = "DeviceApi";

    /** Only holds the application context, so it can't leak an activity. */
    @SuppressLint("StaticFieldLeak")
    @Nullable private static LocalSocketManager sManager;
    @Nullable private static CommandRouter sRouter;

    private DeviceApiServer() {}

    public static synchronized void start(@NonNull Context context, @NonNull CommandRouter router) {
        stop();
        sRouter = router;

        LocalSocketRunConfig config = new LocalSocketRunConfig(TITLE, DeviceApi.SOCKET_PATH, new Client());
        // Scans and notification streams can legitimately run for a long time.
        config.setDeadline(0L);

        LocalSocketManager manager = new LocalSocketManager(context, config);
        Error error = manager.start();
        if (error != null) {
            Logger.logErrorExtended(LOG_TAG, "Failed to start " + TITLE + " server\n" + error);
            return;
        }
        sManager = manager;
        Logger.logDebug(LOG_TAG, TITLE + " server listening at \"" + DeviceApi.SOCKET_PATH + "\"");
    }

    public static synchronized void stop() {
        if (sManager != null) {
            Error error = sManager.stop();
            if (error != null) Logger.logErrorExtended(LOG_TAG, "Failed to stop " + TITLE + " server\n" + error);
            sManager = null;
        }
    }

    public static synchronized boolean isRunning() {
        return sManager != null && sManager.isRunning();
    }

    @Nullable
    private static synchronized CommandRouter getRouter() {
        return sRouter;
    }

    /** Serve a connected client: read the request, run it and send the result. */
    static void serve(@NonNull Context context, @NonNull LocalClientSocket clientSocket) {
        CommandOutput out = new CommandOutput(frame -> clientSocket.send(frame) == null);
        int exitCode;
        try {
            DeviceApiProtocol.Request request = readRequest(clientSocket);
            CommandRouter router = getRouter();
            if (router == null) {
                out.printlnErr(DeviceApi.CLI_NAME + ": device API is not available");
                exitCode = CommandException.EXIT_UNAVAILABLE;
            } else {
                exitCode = router.run(context, request.args, request.isTty(), out);
            }
        } catch (DeviceApiProtocol.ProtocolException e) {
            out.printlnErr(DeviceApi.CLI_NAME + ": " + e.getMessage());
            exitCode = CommandException.EXIT_FAILURE;
        } catch (Throwable t) {
            // Never let a command bug crash the app process that also hosts the terminal sessions.
            Logger.logStackTraceWithMessage(LOG_TAG, "Unexpected failure while serving client", t);
            out.printlnErr(DeviceApi.CLI_NAME + ": internal error: " + t);
            exitCode = CommandException.EXIT_FAILURE;
        }
        out.exit(exitCode);
    }

    @NonNull
    private static DeviceApiProtocol.Request readRequest(@NonNull LocalClientSocket clientSocket)
        throws DeviceApiProtocol.ProtocolException {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        LocalClientSocket.MutableInt bytesRead = new LocalClientSocket.MutableInt(0);
        while (true) {
            Error error = clientSocket.read(buffer, bytesRead);
            if (error != null)
                throw new DeviceApiProtocol.ProtocolException("Failed to read request: " + error.getMinimalErrorString());
            if (bytesRead.value <= 0) break;
            request.write(buffer, 0, bytesRead.value);
            if (request.size() > DeviceApiProtocol.MAX_REQUEST_SIZE)
                throw new DeviceApiProtocol.ProtocolException("Request is too large");
        }
        byte[] data = request.toByteArray();
        return DeviceApiProtocol.decodeRequest(data, data.length);
    }

    /** {@link LocalSocketManager} callbacks. Errors are logged by the base class. */
    private static final class Client extends LocalSocketManagerClientBase {

        @Override
        public void onClientAccepted(@NonNull LocalSocketManager localSocketManager,
                                     @NonNull LocalClientSocket clientSocket) {
            try {
                serve(localSocketManager.getContext(), clientSocket);
            } finally {
                clientSocket.closeClientSocket(false);
            }
        }

        @Override
        protected String getLogTag() {
            return LOG_TAG;
        }

    }

}
