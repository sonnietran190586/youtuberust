package com.example

import android.content.Intent
import android.os.BatteryManager
import com.example.core.ChargingStateMonitor
import com.example.data.model.PowerMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PowerModeUnitTest {
    @Test
    fun `only auto follows the charger`() {
        assertEquals(listOf(false, false), listOf(true, false).map { PowerMode.FULL.saves(it) })
        assertEquals(listOf(true, true), listOf(true, false).map { PowerMode.SAVE.saves(it) })
        assertEquals(listOf(false, true), listOf(true, false).map { PowerMode.AUTO.saves(it) })
    }

    @Test
    fun `a full battery without a plug is not charging`() {
        fun battery(plugged: Int) = Intent().putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_FULL).putExtra(BatteryManager.EXTRA_PLUGGED, plugged)
        assertEquals(false, ChargingStateMonitor.isChargingFromIntent(battery(0)))
        assertEquals(true, ChargingStateMonitor.isChargingFromIntent(battery(BatteryManager.BATTERY_PLUGGED_AC)))
    }
}
