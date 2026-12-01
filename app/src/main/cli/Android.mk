# Builds the `nova` device API client. It is built by the buildNovaCli task in app/build.gradle,
# separately from the app's ndkBuild, since it is an executable that gets packaged as libnova.so.
LOCAL_PATH := $(call my-dir)

# IMPORTANT: Must be kept in sync with DeviceApi.SOCKET_PATH, which is verified by DeviceApiProtocolTest.
DEFAULT_SOCKET_PATH := /data/data/com.termux/files/apps/com.termux/device-api/device.sock

include $(CLEAR_VARS)
LOCAL_MODULE := nova
LOCAL_SRC_FILES := nova.c
LOCAL_CFLAGS := -std=c11 -Wall -Wextra -Werror -Os -DDEFAULT_SOCKET_PATH=\"$(DEFAULT_SOCKET_PATH)\"
LOCAL_LDFLAGS := -Wl,--gc-sections
include $(BUILD_EXECUTABLE)
