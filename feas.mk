#
# Copyright (C) 2026 zclkkk
#
# SPDX-License-Identifier: Apache-2.0
#

PRODUCT_SOONG_NAMESPACES += hardware/feas

PRODUCT_PACKAGES += \
    feas-services \
    libfeas-powerpolicy

PRODUCT_SYSTEM_SERVER_JARS_EXTRA += \
    system_ext:feas-services

PRODUCT_VENDOR_PROPERTIES += \
    persist.vendor.feas.enable=true \
    vendor.powerhal.feas.seq=0
