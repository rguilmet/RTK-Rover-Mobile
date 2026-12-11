package com.rtkrover.mobile

import com.fic.ble.sdk.FicConnectionPhase
import com.rtkrover.mobile.service.BreadcrumbPoint
import com.rtkrover.mobile.service.appendBreadcrumbIfMoved
import com.rtkrover.mobile.service.shouldRunOfflineAudioForegroundService
import com.rtkrover.mobile.service.shouldRunPhoneSensors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSourceArbitrationTest {

  @Test
  fun phoneSensorsFollowBlePriorityForegroundPauseAndAudioOverride() {
    // Disconnected + enabled + perm + foreground -> ON
    assertTrue(
      shouldRunPhoneSensors(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = true,
        appInForeground = true,
        phoneAudioEnabled = false
      )
    )

    // Backgrounded with Audio OFF -> PAUSED to save battery
    assertFalse(
      shouldRunPhoneSensors(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = true,
        appInForeground = false,
        phoneAudioEnabled = false
      )
    )

    // Backgrounded with Audio ON -> STAYS ACTIVE for pocketed guidance
    assertTrue(
      shouldRunPhoneSensors(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = true,
        appInForeground = false,
        phoneAudioEnabled = true
      )
    )

    // BLE Connected -> YIELDS immediately to ROVER_RTK
    assertFalse(
      shouldRunPhoneSensors(
        blePhase = FicConnectionPhase.CONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = true,
        appInForeground = true,
        phoneAudioEnabled = true
      )
    )

    // Toggle OFF or missing permission -> OFF
    assertFalse(
      shouldRunPhoneSensors(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = false,
        hasLocationPerm = true,
        appInForeground = true,
        phoneAudioEnabled = true
      )
    )
    assertFalse(
      shouldRunPhoneSensors(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = false,
        appInForeground = true,
        phoneAudioEnabled = true
      )
    )
  }

  @Test
  fun offlineAudioFgsRunsOnlyWhenDisconnectedBackgroundedAudioOnWithPerm() {
    assertTrue(
      shouldRunOfflineAudioForegroundService(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = true,
        appInForeground = false,
        phoneAudioEnabled = true
      )
    )
    assertFalse(
      shouldRunOfflineAudioForegroundService(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = true,
        appInForeground = true,
        phoneAudioEnabled = true
      )
    )
    assertFalse(
      shouldRunOfflineAudioForegroundService(
        blePhase = FicConnectionPhase.CONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = true,
        appInForeground = false,
        phoneAudioEnabled = true
      )
    )
    assertFalse(
      shouldRunOfflineAudioForegroundService(
        blePhase = FicConnectionPhase.DISCONNECTED,
        offlinePhoneGpsEnabled = true,
        hasLocationPerm = false,
        appInForeground = false,
        phoneAudioEnabled = true
      )
    )
  }

  @Test
  fun breadcrumbsEnforcePerSourceStepAndInsertSegmentBreakOnHandover() {
    val startLat = 42.3601000
    val startLon = -71.0940000

    // Null-island coordinates are ignored
    val (ignoredList, ignoredAdded) = appendBreadcrumbIfMoved(
      existing = emptyList(),
      lat = 0.0,
      lon = 0.0,
      isPhoneSource = true,
      forceSegmentBreak = false
    )
    assertFalse(ignoredAdded)
    assertTrue(ignoredList.isEmpty())

    // First valid PHONE_GPS point starts a new segment
    val (list1, added1) = appendBreadcrumbIfMoved(
      existing = emptyList(),
      lat = startLat,
      lon = startLon,
      isPhoneSource = true,
      forceSegmentBreak = false
    )
    assertTrue(added1)
    assertEquals(1, list1.size)
    assertTrue(list1[0].isPhoneSource)
    assertTrue(list1[0].segmentBreak)

    // ~1.11 m step (< 1.5 m phone filter) is suppressed
    val (list2, added2) = appendBreadcrumbIfMoved(
      existing = list1,
      lat = startLat + 1.0e-5,
      lon = startLon,
      isPhoneSource = true,
      forceSegmentBreak = false
    )
    assertFalse(added2)
    assertEquals(1, list2.size)

    // ~2.22 m step (>= 1.5 m phone filter) is accepted with segmentBreak = false
    val (list3, added3) = appendBreadcrumbIfMoved(
      existing = list2,
      lat = startLat + 2.0e-5,
      lon = startLon,
      isPhoneSource = true,
      forceSegmentBreak = false
    )
    assertTrue(added3)
    assertEquals(2, list3.size)
    assertFalse(list3[1].segmentBreak)

    // Handover to ROVER_RTK forces segmentBreak = true even on tiny offset
    val (list4, added4) = appendBreadcrumbIfMoved(
      existing = list3,
      lat = startLat + 2.0e-5 + 1.0e-6,
      lon = startLon,
      isPhoneSource = false,
      forceSegmentBreak = false
    )
    assertTrue(added4)
    assertEquals(3, list4.size)
    assertFalse(list4[2].isPhoneSource)
    assertTrue(list4[2].segmentBreak)

    // ROVER_RTK uses 0.25 m step (~1.11 m step accepted, 0.11 m step suppressed)
    val (_, addedSmallRtk) = appendBreadcrumbIfMoved(
      existing = list4,
      lat = list4.last().lat + 1.0e-6,
      lon = startLon,
      isPhoneSource = false,
      forceSegmentBreak = false
    )
    assertFalse(addedSmallRtk)

    val (list5, addedMoveRtk) = appendBreadcrumbIfMoved(
      existing = list4,
      lat = list4.last().lat + 1.0e-5,
      lon = startLon,
      isPhoneSource = false,
      forceSegmentBreak = false
    )
    assertTrue(addedMoveRtk)
    assertEquals(4, list5.size)
    assertFalse(list5[3].segmentBreak)
  }
}
