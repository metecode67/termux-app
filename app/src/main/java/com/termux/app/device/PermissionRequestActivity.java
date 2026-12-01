package com.termux.app.device;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Invisible activity that shows the system permission prompt on behalf of a device command
 * running on a background thread, which can't request permissions itself.
 */
public class PermissionRequestActivity extends Activity {

    private static final String LOG_TAG = "PermissionRequestActivity";
    private static final String EXTRA_PERMISSIONS = "permissions";
    private static final String EXTRA_REQUEST_ID = "request_id";

    public enum Result { ANSWERED, TIMED_OUT }

    /** Checked while waiting so a disconnected client stops waiting. */
    public interface Liveness {
        void check() throws CommandException;
    }

    private static final AtomicInteger sNextRequestId = new AtomicInteger(1);
    private static final Map<Integer, CountDownLatch> sPendingRequests = new ConcurrentHashMap<>();

    /**
     * Show the permission prompt and block until it is answered or the timeout elapses. Must not be
     * called on the main thread.
     */
    @NonNull
    public static Result request(@NonNull Context context, @NonNull String[] permissions, long timeoutMillis,
                                 @Nullable Liveness liveness) throws CommandException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return Result.ANSWERED; // Granted at install.

        int requestId = sNextRequestId.getAndIncrement();
        CountDownLatch latch = new CountDownLatch(1);
        sPendingRequests.put(requestId, latch);
        try {
            Intent intent = new Intent(context, PermissionRequestActivity.class)
                .putExtra(EXTRA_PERMISSIONS, permissions)
                .putExtra(EXTRA_REQUEST_ID, requestId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            context.startActivity(intent);

            long deadline = SystemClock.elapsedRealtime() + timeoutMillis;
            while (SystemClock.elapsedRealtime() < deadline) {
                if (latch.await(CommandContext.KEEPALIVE_INTERVAL_MS, TimeUnit.MILLISECONDS))
                    return Result.ANSWERED;
                if (liveness != null) liveness.check();
            }
            return Result.TIMED_OUT;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.TIMED_OUT;
        } finally {
            sPendingRequests.remove(requestId);
        }
    }

    private int mRequestId;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mRequestId = getIntent().getIntExtra(EXTRA_REQUEST_ID, -1);
        String[] permissions = getIntent().getStringArrayExtra(EXTRA_PERMISSIONS);
        if (permissions == null || permissions.length == 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            complete();
            return;
        }
        // Don't prompt again after a configuration change recreated the activity.
        if (savedInstanceState == null) {
            Logger.logDebug(LOG_TAG, "Requesting permissions for device command");
            requestPermissions(permissions, 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        complete();
    }

    private void complete() {
        CountDownLatch latch = sPendingRequests.get(mRequestId);
        if (latch != null) latch.countDown();
        finish();
        overridePendingTransition(0, 0);
    }

}
