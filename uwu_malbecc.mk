#
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

# Inherit from those products. Most specific first.
$(call inherit-product, $(SRC_TARGET_DIR)/product/core_64_bit_only.mk)
$(call inherit-product, $(SRC_TARGET_DIR)/product/aosp_base.mk)
$(call inherit-product, $(SRC_TARGET_DIR)/product/large_screen_common.mk)

TARGET_NO_TELEPHONY := true

# Inherit from malbec device
$(call inherit-product, device/lenovo/malbecc/device.mk)

# Device type
# Select from phone, tablet, or foldable.
UWU_DEVICE_TYPE := tablet

# Whether the device supports telephony
# Select from true or false.
UWU_SUPPORTS_TELEPHONY := false

# OPTIONAL: Device maintainer
UWU_MAINTAINER := Aessd

$(call inherit-product, vendor/uwu/config/common.mk)

# Settings
PRODUCT_PACKAGES += \
    qti-telephony-utils \
    qti_telephony_utils.xml

PRODUCT_NAME := uwu_malbecc
PRODUCT_DEVICE := malbecc
PRODUCT_MANUFACTURER := Lenovo
PRODUCT_BRAND := Lenovo
PRODUCT_MODEL := TB376FC

TARGET_SCREEN_WIDTH := 2190
TARGET_CALL_RECORDING_SUPPORTED := false

PRODUCT_SYSTEM_NAME := malbecc
PRODUCT_SYSTEM_DEVICE := malbecc

PRODUCT_BUILD_PROP_OVERRIDES += \
    BuildDesc="TB376FC-user 16 BQ2A.250610.001-BP2A.250605.031.A3 2.0.10.485_261028 release-keys" \
    BuildFingerprint=Lenovo/TB376FC/TB376FC:16/BQ2A.250610.001-BP2A.250605.031.A3/ZUXOS_2.0.10.485_261028_PRC:user/release-keys \
    DeviceName=$(PRODUCT_SYSTEM_DEVICE) \
    DeviceProduct=$(PRODUCT_SYSTEM_NAME)

PRODUCT_GMS_CLIENTID_BASE := android-lenovo
