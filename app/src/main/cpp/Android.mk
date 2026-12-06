LOCAL_PATH := $(call my-dir)

# libusb（Android 适配版，通过 libusb_wrap_sys_device 使用 UsbDeviceConnection 的 fd）
include $(CLEAR_VARS)
LOCAL_MODULE := usb
LOCAL_SRC_FILES := \
    libusb/libusb/core.c \
    libusb/libusb/descriptor.c \
    libusb/libusb/hotplug.c \
    libusb/libusb/io.c \
    libusb/libusb/sync.c \
    libusb/libusb/strerror.c \
    libusb/libusb/os/linux_usbfs.c \
    libusb/libusb/os/poll_posix.c \
    libusb/libusb/os/threads_posix.c \
    libusb/libusb/os/linux_netlink.c
LOCAL_C_INCLUDES := \
    $(LOCAL_PATH)/libusb/android \
    $(LOCAL_PATH)/libusb/libusb \
    $(LOCAL_PATH)/libusb/libusb/os
LOCAL_EXPORT_C_INCLUDES := $(LOCAL_PATH)/libusb/libusb
LOCAL_CFLAGS := -std=gnu99 -Wno-unused-parameter -Wno-sign-compare -Wno-unused-function
include $(BUILD_STATIC_LIBRARY)

# librtlsdr + JNI 桥
include $(CLEAR_VARS)
LOCAL_MODULE := rtlsdr
LOCAL_SRC_FILES := \
    librtlsdr/src/librtlsdr.c \
    librtlsdr/src/tuner_e4k.c \
    librtlsdr/src/tuner_fc0012.c \
    librtlsdr/src/tuner_fc0013.c \
    librtlsdr/src/tuner_fc2580.c \
    librtlsdr/src/tuner_r82xx.c \
    rtl_jni.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)/librtlsdr/include
LOCAL_CFLAGS := -std=gnu99 -O2 -Wno-unused-parameter -Wno-sign-compare \
    -Wno-unused-function -Wno-unused-variable
LOCAL_STATIC_LIBRARIES := usb
LOCAL_LDLIBS := -llog
include $(BUILD_SHARED_LIBRARY)
