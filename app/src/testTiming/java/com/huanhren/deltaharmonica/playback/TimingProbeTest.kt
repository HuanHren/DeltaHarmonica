package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.midi.ScriptEvent
import com.huanhren.deltaharmonica.model.Region
import org.junit.Assert.*
import org.junit.Test

class TimingProbeTest {
    @Test fun timestampsKeepTheirMeaning() {
        val rows = RootRows()
        val events = (5..8).map {
            PlannedEvent(it, 50, 60, 180, false, true,
                ScriptEvent(50, 130, 61, "NOTE_1", Region.NATURAL, true))
        }
        rows.receipt(5, 1234, 1356, "OK")
        rows.planned(5, 1231)
        rows.receipt(6, 1500, null, "UNCONFIRMED")
        rows.receipt(7, 1800, 1990, "ACCESS_系统报告完成")
        val csv = buildString { rows.write(this, events) }.trim().lines()
        val header = csv.first().split(",")
        val data = csv.drop(1).map { header.zip(it.split(",")).toMap() }
        assertEquals("6", data[0]["event"])
        assertEquals("122", data[0]["holdMs"])
        assertEquals("120", data[0]["plannedHoldMs"])
        assertEquals("3", data[0]["lateMs"])
        assertEquals("", data[1]["holdMs"])
        assertEquals("", data[2]["downUptimeMs"])
        assertEquals("", data[2]["upUptimeMs"])
        assertEquals("1990", data[2]["callbackMs"])
        assertEquals("NO_RECEIPT", data[3]["status"])
    }

    @Test fun syncPulseHasGuardSilence() {
        val signal = syncBuffer()
        assertTrue(signal.take(14400).all { it == 0.toShort() })
        assertTrue(signal.drop(16800).all { it == 0.toShort() })
        assertTrue(signal.max() in 2900..3000)
    }
}
