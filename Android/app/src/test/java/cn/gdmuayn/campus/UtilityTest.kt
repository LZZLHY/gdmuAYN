package cn.gdmuayn.campus

import org.junit.Assert.*
import org.junit.Test

class UtilityTest {
    @Test fun rechargePromptIsForFreshApplicableReadingsOnly() {
        val sample = UtilitySnapshot("样例", 1000, listOf(MeterPoint(990, "2".toBigDecimal(), "0".toBigDecimal())), "水电")
        val limits = Thresholds("2", "1")
        assertEquals("余电和余水偏低，请及时充值", sample.rechargeHint(limits, 1000))
        assertEquals("余水偏低，请及时充值", sample.rechargeHint(Thresholds(), 1000))
        assertNull(sample.copy(project = "空调电费").rechargeHint(Thresholds(), 1000))
        assertNull(sample.copy(pending = true).rechargeHint(limits, 1000))
        assertNull(sample.rechargeHint(limits, 5000))
        assertFalse(balanceCard(true, sample.copy(pending = true), limits, 1000).low)
        assertFalse(meterSummary(true, sample.copy(pending = true), limits, 1000).low)
    }
    @Test fun unrelatedZeroDoesNotEnableMeter() {
        val ac = UtilitySnapshot("样例", 1, emptyList(), "空调电费充值")
        assertTrue(ac.hasPower)
        assertFalse(ac.hasWater)
        val cold = ac.copy(project = "冷水费充值")
        assertTrue(cold.hasWater)
        assertFalse(cold.hasPower)
    }
    @Test fun thresholdCrossingsAreIndependent() {
        assertTrue(Thresholds("0", "0.125").valid())
        assertFalse(Thresholds("-1", "").valid())
        assertFalse(Thresholds("NaN", "").valid())
        assertFalse(Thresholds("", "1e3").valid())
        assertFalse(Thresholds("", "3.1234").valid())
        assertFalse(Thresholds().enabled)
        val first = meterAlert("1.25".toBigDecimal(), "1.250", false)
        assertTrue(first.notify)
        val repeat = meterAlert("-1".toBigDecimal(), "1.250", first.low)
        assertFalse(repeat.notify)
        assertTrue(repeat.low)
        val normal = meterAlert("1.250001".toBigDecimal(), "1.250", repeat.low)
        assertFalse(normal.low)
        assertTrue(meterAlert("0".toBigDecimal(), "0", normal.low).notify)
        assertFalse(meterAlert("-1".toBigDecimal(), "", false).notify)
    }
    @Test fun rejectFutureStaleAndReorderedSamples() {
        assertTrue(usablePoint(100, 100 + MAX_SAMPLE_AGE, 100))
        assertFalse(usablePoint(100, 101 + MAX_SAMPLE_AGE, 0))
        assertFalse(usablePoint(101, 100, 0))
        assertFalse(usablePoint(99, 100, 100))
        assertFalse(usablePoint(0, 100, 0))
    }
}
