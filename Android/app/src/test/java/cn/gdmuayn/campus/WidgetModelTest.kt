package cn.gdmuayn.campus

import cn.gdmuayn.core.*
import org.junit.Assert.*
import org.junit.Test

class WidgetModelTest{
    @Test fun cellsRespondToRealBounds(){
        assertEquals(CardSize.Small,CardSize.fit(170,175))
        assertEquals(CardSize.Wide,CardSize.fit(360,220))
        assertEquals(CardSize.Large,CardSize.fit(360,280))
    }
    @Test fun classMatchesHomeAndNoPlaceLeaks(){
        val m=Meeting(1,"仪器分析（Ⅱ）","A3-5","课程",30,1170,1270,1,3)
        val others=listOf(m.copy(id=2,title="考试",category="考试",day=31,from=540,until=630,interval=0,repeats=1),m)
        for(minute in listOf(0,1170,1269,1270)){
            val data=scheduleCard(others,30,minute,false)
            assertEquals(nextMeeting(others,30,minute)!!.meeting.title,data.first!!.title)
            assertEquals(minute in 1170 until 1270,data.first!!.active)
        }
        assertEquals("明天",scheduleCard(others,29,1,false).first!!.whenText)
        assertEquals("19:30 – 21:10",scheduleCard(others,30,100,false).first!!.time)
        assertFalse(scheduleCard(others,30,100,true).toString().contains("A3-5"))
        assertEquals(3,scheduleCard(others,30,100,false).items.size)
        assertNull(scheduleCard(others,48,0,false).first)
    }
    @Test fun neverInventMissingMeterOrEstimateConsumption(){
        val raw=UtilitySnapshot("不在桌面展示",9100,listOf(MeterPoint(9090,"-0.25".toBigDecimal(),"0".toBigDecimal()),
            MeterPoint(7290,"-2.1".toBigDecimal(),"0".toBigDecimal())),"空调电费")
        val series=balanceCard(true,raw,Thresholds(),9100)
        assertTrue(series.low&&series.canCompare)
        assertNull(series.water)
        assertEquals("+1.85",series.power!!.delta)
        assertEquals("-0.25",series.power.value)
        assertFalse(series.toString().contains("不在桌面展示"))
        assertFalse(balanceCard(false,raw,Thresholds(),9100).hasReadings)
        assertFalse(balanceCard(true,null,Thresholds(),9100).low)
        val stale=balanceCard(true,raw,Thresholds(),13000)
        assertTrue(stale.stale);assertFalse(stale.low||stale.canCompare)
        val water=balanceCard(true,raw.copy(project="水表"),Thresholds(water="1.0"),9100)
        assertNull(water.power);assertEquals("0",water.water!!.value);assertTrue(water.low)
        assertFalse(balanceCard(true,raw.copy(history=raw.history.take(1)),Thresholds(),9100).canCompare)
    }
}
