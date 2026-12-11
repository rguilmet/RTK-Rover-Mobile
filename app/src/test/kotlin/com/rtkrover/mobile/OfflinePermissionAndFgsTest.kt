package com.rtkrover.mobile

import android.Manifest
import android.content.pm.ServiceInfo
import android.os.Build
import com.rtkrover.mobile.service.locationRequiredPermissions
import com.rtkrover.mobile.service.resolveForegroundServiceTypeMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePermissionAndFgsTest {

  @Test
  fun locationRequiredPermissionsIncludeFineAndCoarse() {
    val perms = locationRequiredPermissions().toSet()
    assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in perms)
    assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in perms)
    assertEquals(2, perms.size)
  }

  @Test
  fun fgsMaskReturnsZeroBelowApi29() {
    val mask = resolveForegroundServiceTypeMask(
      sdkInt = Build.VERSION_CODES.P,
      includeConnectedDevice = true,
      includeDataSync = true,
      includeLocation = true,
      hasLocationPerm = true
    )
    assertEquals(0, mask)
  }

  @Test
  fun fgsMaskOmitsLocationWhenLocationDisabledOrPermissionMissing() {
    val bleOnly = resolveForegroundServiceTypeMask(
      sdkInt = 36,
      includeConnectedDevice = true,
      includeDataSync = true,
      includeLocation = false,
      hasLocationPerm = false
    )
    assertEquals(
      ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
      bleOnly
    )

    val requestedWithoutPerm = resolveForegroundServiceTypeMask(
      sdkInt = 36,
      includeConnectedDevice = true,
      includeDataSync = true,
      includeLocation = true,
      hasLocationPerm = false
    )
    assertEquals(
      ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
      requestedWithoutPerm
    )
  }

  @Test
  fun fgsMaskIncludesLocationOnlyWhenRequestedAndPermitted() {
    val offlineAudioMask = resolveForegroundServiceTypeMask(
      sdkInt = 36,
      includeConnectedDevice = false,
      includeDataSync = true,
      includeLocation = true,
      hasLocationPerm = true
    )
    assertEquals(
      ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
      offlineAudioMask
    )
  }
}
