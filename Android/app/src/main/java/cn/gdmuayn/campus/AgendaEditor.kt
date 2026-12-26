package cn.gdmuayn.campus

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.gdmuayn.core.*
import java.time.LocalDate

fun pickDate(ctx:Context,date:LocalDate,selected:(LocalDate)->Unit){
    DatePickerDialog(ctx,{_,year,month,day->selected(LocalDate.of(year,month+1,day))},date.year,date.monthValue-1,date.dayOfMonth).show()
}
@Composable fun WeekPicker(d:LocalDate,today:LocalDate,all:List<Meeting>,select:(LocalDate)->Unit){
    val start=d.minusDays(d.dayOfWeek.value-1L)
    val ctx=LocalContext.current
    Surface(shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface){
        Column(Modifier.padding(8.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={select(d.minusWeeks(1))}){Text("上周")}
                TextButton(onClick={pickDate(ctx,d,select)}){Text(start.monthValue.toString()+" 月 "+start.dayOfMonth+" 日起 ▾",fontWeight=FontWeight.Bold)}
                TextButton(onClick={select(d.plusWeeks(1))}){Text("下周")}
            }
            Row(Modifier.fillMaxWidth()){
                for(i in 0..6) {
                    val day=start.plusDays(i.toLong())
                    val active=day==d
                    val ink=when{active->MaterialTheme.colorScheme.onPrimary;day==today->MaterialTheme.colorScheme.primary;else->MaterialTheme.colorScheme.onSurface}
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                        .clickable {select(day)}.padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally){
                        Text("一二三四五六日"[i].toString(),fontSize=13.sp,color=ink)
                        Text(day.dayOfMonth.toString(),color=ink,fontWeight=FontWeight.Bold,fontSize=16.sp)
                        val total=all.count{it.on(day.toEpochDay())}
                        Text(if(total>0)total.toString()+"项" else if(day==today)"今天" else " ",fontSize=11.sp,color=ink)
                    }
                }
            }
        }
    }
}

@Composable fun EditLesson(initial:Meeting,all:List<Meeting>,dismiss:()->Unit,save:(Meeting,Boolean)->Unit){
    val ctx=LocalContext.current
    var name by remember {mutableStateOf(if(initial.id==0L)"" else initial.title)}
    var place by remember {mutableStateOf(initial.place)}
    var kind by remember {mutableStateOf(initial.category)}
    var date by remember {mutableStateOf(LocalDate.ofEpochDay(initial.day))}
    var start by remember {mutableIntStateOf(initial.from)}
    var end by remember {mutableIntStateOf(initial.until)}
    var note by remember {mutableStateOf(initial.note)}
    var interval by remember {mutableIntStateOf(initial.interval)}
    var count by remember {mutableStateOf(if(initial.interval==0)"16" else initial.repeats.toString())}
    var deleting by remember {mutableStateOf(false)}
    val times=if(interval==0)1 else count.toIntOrNull()?.takeIf{it in 1..32}
    val valid=name.isNotBlank() && end>start && times!=null
    val candidate=if(valid)Meeting(initial.id,name.trim(),place.trim(),kind,date.toEpochDay(),start,end,interval,times!!,note.trim()) else null
    val conflict=candidate?.let { m->all.firstOrNull { it.id!=initial.id&&it.clashes(m) } }
    val isNew=initial.id==0L
    AlertDialog(onDismissRequest=dismiss, title={Text(if(isNew)"添加日程" else if(initial.interval>0)"编辑整组日程" else "编辑日程")},
        text={
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(name,{name=it.take(60)},label={Text("名称")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    listOf("课程","实验","考试","其他").forEach { s->FilterChip(kind==s,{kind=s},{Text(s)}) }
                }
                OutlinedTextField(place,{place=it.take(60)},label={Text("地点（可选）")},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedButton(onClick={pickDate(ctx,date){date=it}},modifier=Modifier.fillMaxWidth()){
                    Text(date.year.toString()+" 年 "+date.shortDate())
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    OutlinedButton(onClick={TimePickerDialog(ctx,{_,h,m->start=h*60+m;if(end<=start)end=(start+90).coerceAtMost(1439)},start/60,start%60,true).show()},modifier=Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text("开始 "+clockText(start))}
                    OutlinedButton(onClick={TimePickerDialog(ctx,{_,h,m->end=h*60+m},end/60,end%60,true).show()},modifier=Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text("结束 "+clockText(end))}
                }
                if(end<=start)Text("结束时间应晚于开始时间",color=MaterialTheme.colorScheme.error)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    listOf("单次","每周","每两周").forEachIndexed { k,label->FilterChip(k==interval,{interval=k},{Text(label)}) }
                }
                if(interval>0)OutlinedTextField(count,{count=it.filter(Char::isDigit).take(2)},label={Text("总次数（1–32，含首次）")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(note,{note=it.take(180)},label={Text("备注（可选）")},maxLines=3,modifier=Modifier.fillMaxWidth())
                if(conflict!=null)Text("与“"+conflict.title+"”有时间重叠，仍可保存。",color=MaterialTheme.colorScheme.error)
                if(!isNew)TextButton(onClick={deleting=true}){Text(if(initial.interval>0)"删除整组" else "删除日程",color=MaterialTheme.colorScheme.error)}
            }
        },confirmButton={Button(enabled=valid,onClick={candidate?.let{save(it,false)}}){Text("保存")}},
        dismissButton={TextButton(onClick=dismiss){Text("取消")}})
    if(deleting)AlertDialog(onDismissRequest={deleting=false},title={Text(if(initial.interval>0)"删除这一整组日程？" else "删除这条日程？")},text={Text(initial.title)},
        confirmButton={TextButton(onClick={save(initial,true)}){Text("确认删除")}},dismissButton={TextButton(onClick={deleting=false}){Text("取消")}})
}
