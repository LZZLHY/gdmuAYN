package cn.gdmuayn.campus

import cn.gdmuayn.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class DayFocusTest {
    private val sunday=LocalDate.of(2026,12,27)
    private val tuesday=sunday.minusDays(5)
    private val evening=ClassPeriod("药学文献检索","A5-6","演示教师",2,"10-11","16周",10,11,1170,1260)
    private val afternoon=evening.copy(course="中药鉴定学",sections="6-7",first=6,last=7,fromMinute=870,untilMinute=960)
    private val rows=listOf(evening,afternoon,evening.copy(weekday=4,course="中药化学"))
    private fun focus(day:LocalDate,today:LocalDate=sunday,minute:Int=120,pick:List<ClassPeriod> = emptyList())=
        coursesInFocus(rows,pick,day,today,minute,CampusCalendar(),false)

    @Test fun emptySundayDoesNotInheritTuesday(){
        assertTrue(focus(sunday).isEmpty())
        assertTrue(focus(sunday,pick=listOf(evening,afternoon)).isEmpty())
        assertTrue(focus(tuesday.plusDays(1)).isEmpty())
    }
    @Test fun todayUsesOnlyActiveOrUpcomingAndRespectsExplicitTaps(){
        assertEquals(afternoon,focus(tuesday,tuesday,869).single())
        assertEquals(afternoon,focus(tuesday,tuesday,870).single())
        assertEquals(evening,focus(tuesday,tuesday,960).single())
        assertEquals(evening,focus(tuesday,tuesday,1259).single())
        assertTrue(focus(tuesday,tuesday,1260).isEmpty())
        assertEquals(evening,focus(tuesday,tuesday,1260,listOf(evening)).single())
        assertEquals(afternoon,focus(tuesday).single())
    }
    @Test fun unknownTimeAndPreviewNeverGuessADay(){
        val missing=evening.copy(fromMinute=null,untilMinute=null)
        fun resolve(day:LocalDate,preview:Boolean,picked:List<ClassPeriod>)=
            coursesInFocus(listOf(missing),picked,day,day,1080,CampusCalendar(),preview)
        assertTrue(resolve(sunday,false,listOf(missing)).isEmpty())
        assertEquals(missing,resolve(tuesday,false,emptyList()).single())
        assertTrue(resolve(sunday,true,emptyList()).isEmpty())
        assertEquals(missing,resolve(sunday,true,listOf(missing)).single())
        assertTrue(resolve(tuesday,true,listOf(evening)).isEmpty())
    }
    @Test fun voiceIsContextualAndDoesNotRepeatWithinTenTaps(){
        for(cantonese in listOf(false,true))for(scene in Moment.entries){
            val deck=GreetingDeck(Random(12))
            val lines=List(20){deck.next(scene,cantonese)}
            assertEquals(10,lines.take(10).distinct().size)
            assertEquals(10,lines.takeLast(10).distinct().size)
            assertTrue(lines.zipWithNext().all{it.first!=it.second})
            assertTrue(lines.all{it.length<=11})
        }
        val lesson=Meeting(3,"生理学实验","","课程",0,600,690)
        assertEquals(Moment.LAB,greetingMoment(585,lesson,false))
        assertEquals(Moment.CLASS,greetingMoment(600,lesson,false))
        assertEquals(Moment.EXAM,greetingMoment(585,lesson.copy(category="考试"),false))
        assertEquals(Moment.DAWN,greetingMoment(128,null,false))
        assertEquals(Moment.FREE,greetingMoment(920,null,false))
        assertEquals(Moment.BREAK,greetingMoment(920,null,true))
    }
    @Test fun homeMeterShowsOnlyCurrentAvailableFields(){
        val point=MeterPoint(5000,(-1.5).toBigDecimal(),0.toBigDecimal())
        val data=UtilitySnapshot("样例房间不应出现",5020,listOf(point),"空调电费")
        val limits=Thresholds("2","5")
        assertEquals("绑定宿舍",meterSummary(false,data,limits,5050).text)
        assertEquals("查看余量",meterSummary(true,null,limits,5050).text)
        val power=meterSummary(true,data,limits,5050)
        assertEquals("余电 -1.5 度",power.text)
        assertTrue(power.low)
        assertEquals("余水 0 吨",meterSummary(true,data.copy(project="水费"),limits,5050).text)
        assertFalse(meterSummary(true,data.copy(project="水费"),Thresholds(),5050).low)
        assertEquals("查看上次读数",meterSummary(true,data,limits,5000+MAX_SAMPLE_AGE+1).text)
        assertFalse(meterSummary(true,data,limits,4900).low)
    }
}
