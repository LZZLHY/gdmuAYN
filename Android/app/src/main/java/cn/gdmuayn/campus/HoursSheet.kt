package cn.gdmuayn.campus

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.gdmuayn.core.*
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun HoursSheet(slots:Map<Int,Bell>,label:String,data:LocalClasses?,cal:CampusCalendar,dismiss:()->Unit,edit:()->Unit) {
    ModalBottomSheet(onDismissRequest=dismiss,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        containerColor=MaterialTheme.colorScheme.background){
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal=21.dp).padding(bottom=22.dp)){
            Text(label.ifBlank{"上课"}+"作息",fontSize=26.sp,fontFamily=Hand)
            val official=data?.hours?.values?.any{it.slots==slots}==true
            val first=cal.monday?.let{LocalDate.ofEpochDay(it).toString()}
            Hint(listOfNotNull(when{official&&data?.restoredHours==true->"上次校方作息";official->"来自学校教务系统";slots.isNotEmpty()->"本机设置";else->"暂无作息"},first?.let{"第一周从 "+it+" 开始"}).joinToString(" · "),Modifier.padding(vertical=10.dp))
            if(slots.isEmpty())Hint("同步学校课表后会按课程所属校区读取节次，未返回的时间可自行补充。")
            val current=now().minuteOfDay()
            for((n,b) in slots.toSortedMap()){
                val nowSlot=current in b.from until b.until
                val before=slots[n-1]
                if(before!=null&&b.from-before.until>=45){
                    Text(if(b.from<1080)"午间休息" else "晚间休息",fontSize=12.sp,color=MaterialTheme.colorScheme.primary,modifier=Modifier.padding(vertical=6.dp))
                }
                Row(Modifier.fillMaxWidth().background(if(nowSlot)Lemon else MaterialTheme.colorScheme.surface,RoundedCornerShape(12.dp)).padding(horizontal=15.dp,vertical=9.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                    Text("第 "+n+" 节",fontSize=14.sp,color=if(nowSlot)Ink else ink)
                    Text(b.text,fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=if(nowSlot)Ink else ink)
                }
                Spacer(Modifier.height(3.dp))
            }
            Spacer(Modifier.height(14.dp))
            YellowButton("校区与作息设置",onClick=edit)
        }
    }
}
