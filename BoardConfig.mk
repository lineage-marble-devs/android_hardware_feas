#
# Copyright (C) 2026 zclkkk
#
# SPDX-License-Identifier: Apache-2.0
#

# Include this after TARGET_KERNEL_SOURCE is set.

# Export the kernel frame event ABI to libgui.
$(call soong_config_set,libgui,feas_headers,//$(TARGET_KERNEL_SOURCE):feas_uapi)

# Run the controller inside the Power HAL.
$(call soong_config_set,power_libperfmgr,policy_lib,//hardware/feas:libfeas-powerpolicy)

BOARD_VENDOR_SEPOLICY_DIRS += hardware/feas/sepolicy/vendor
