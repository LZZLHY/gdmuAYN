package cn.gdmuayn.campus

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable internal fun FeedbackPage(close:()->Unit,vm:FeedbackModel=viewModel()){
    var discard by remember{mutableStateOf(false)}
    val photos=rememberLauncherForActivityResult(PickMultipleVisualMedia(MAX_PHOTOS)){vm.pick(it,false)}
    val recording=rememberLauncherForActivityResult(PickVisualMedia()){vm.pick(listOfNotNull(it),true)}
    fun leave(){
        when{
            vm.busy->vm.cancel()
            vm.dirty->discard=true
            else->{vm.reset();close()}
        }
    }
    BackHandler{leave()}
    if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("放弃这条反馈？",fontFamily=Hand)},
        text={Text("还没有发送。关闭后会清除文字和临时附件，相册里的原文件会保留。")},
        confirmButton={TextButton(onClick={discard=false;vm.reset();close()}){Text("放弃反馈")}},
        dismissButton={TextButton(onClick={discard=false}){Text("继续编辑")}})
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal=18.dp)){
        PageHead("意见反馈","寄给小鹭的便笺"){CircleAction(Icons.Outlined.Close,if(vm.busy)"取消操作" else "关闭反馈"){leave()}}
        if(vm.ticket.isNotEmpty()){
            Receipt(vm.ticket,{vm.reset()},{leave()})
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                listOf(false,true).forEach{idea->
                    val active=idea==vm.idea
                    val tint=if(idea)Mint else Blush
                    val shape=RoundedCornerShape(17.dp)
                    val color by animateColorAsState(if(active)tint else MaterialTheme.colorScheme.surface,label="便笺分类")
                    Row(Modifier.weight(1f).clip(shape).background(color)
                        .border(if(active)1.6.dp else 1.dp,if(active)Ink else MaterialTheme.colorScheme.outlineVariant,shape)
                        .clickable(enabled=!vm.busy){vm.idea=idea}.semantics{selected=active}
                        .padding(horizontal=12.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        val fg=if(active)Ink else ink
                        Icon(if(idea)Icons.Outlined.Lightbulb else Icons.Outlined.BugReport,null,tint=fg)
                        Text(if(idea)"功能建议" else "问题反馈",Modifier.weight(1f),fontSize=15.sp,color=fg,fontWeight=FontWeight.SemiBold)
                        if(active)Icon(Icons.Outlined.Check,null,tint=fg,modifier=Modifier.size(18.dp))
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            AnimatedContent(vm.idea,label="反馈提示"){idea->
                Text(if(idea)"想让小鹭学会什么？" else "哪里用起来不顺手？",fontFamily=Hand,fontSize=22.sp)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(vm.message,{if(it.length<=2000)vm.message=it},enabled=!vm.busy,
                modifier=Modifier.fillMaxWidth().semantics{contentDescription="反馈内容"},minLines=5,maxLines=9,shape=RoundedCornerShape(16.dp),
                placeholder={Text(if(vm.idea)"比如，希望考试前一天能收到提醒，还能设置提醒时间。" else "告诉我们在哪个页面、做了什么、遇到了什么情况。",fontSize=14.sp)},
                supportingText={Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("必填");Text(vm.message.length.toString()+" / 2000")}})
            Spacer(Modifier.height(16.dp))
            val count=vm.files.count{!it.video}
            val hasVideo=vm.files.any{it.video}
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("图片与录屏",fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                Hint(if(vm.files.isEmpty())"合计限 120 MB" else attachmentSize(vm.files.sumOf{it.bytes})+" / 120 MB")
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                OutlinedButton(modifier=Modifier.weight(1f).heightIn(min=48.dp),enabled=!vm.busy&&count<MAX_PHOTOS,onClick={
                    photos.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                }){Icon(Icons.Outlined.AddPhotoAlternate,null);Spacer(Modifier.width(6.dp));Text("图片 "+count+"/6")}
                OutlinedButton(modifier=Modifier.weight(1f).heightIn(min=48.dp),enabled=!vm.busy&&!hasVideo,onClick={
                    recording.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
                }){Icon(Icons.Outlined.VideoLibrary,null);Spacer(Modifier.width(6.dp));Text(if(hasVideo)"视频 1/1" else "添加视频")}
            }
            Hint("单张图片限 12 MB，MP4 视频限 100 MB。录屏保留原始码流。",Modifier.padding(vertical=8.dp))
            vm.files.forEachIndexed{i,item->key(item.file){AttachmentRow(item,i,!vm.busy){vm.remove(item)}}}
            OutlinedTextField(vm.contact,{vm.contact=it.replace("\n","").replace("\r","").take(100)},enabled=!vm.busy,modifier=Modifier.fillMaxWidth().padding(top=10.dp),
                singleLine=true,shape=RoundedCornerShape(16.dp),label={Text("联系方式（选填）")},placeholder={Text("邮箱或其他方便联系你的方式")})
            Hint("仅将填写的内容、所选附件和应用版本 "+BuildConfig.VERSION_NAME+" 发给开发团队。请先遮住学号、成绩、验证码等隐私信息。",Modifier.padding(top=12.dp,bottom=18.dp))
        }
        AnimatedVisibility(vm.problem.isNotEmpty()){
            Text(vm.problem,fontSize=14.sp,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(vertical=8.dp).semantics{liveRegion=LiveRegionMode.Polite})
        }
        if(vm.busy){
            if(vm.progress<0||vm.progress==100)LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress={vm.progress/100f},modifier=Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(when(vm.progress){-1->vm.status;100->"正在等待回执…";else->"上传中 · "+vm.progress+"%"},Modifier.weight(1f),fontSize=14.sp)
                TextButton(onClick=vm::cancel){Text("取消")}
            }
        }else{
            Spacer(Modifier.height(8.dp))
            YellowButton("发送反馈",vm.message.isNotBlank()){vm.send()}
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable private fun AttachmentRow(item:FeedbackAttachment,index:Int,enabled:Boolean,onRemove:()->Unit){
    Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Box(Modifier.size(60.dp).clip(RoundedCornerShape(13.dp)).background(Sky),contentAlignment=Alignment.Center){
            item.preview?.let{Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)}
            if(item.video)Icon(Icons.Outlined.PlayCircle,null,Modifier.size(30.dp).background(Lemon,RoundedCornerShape(50)),tint=Ink)
        }
        Column(Modifier.weight(1f)){
            Text(if(item.video)"视频 · "+(item.duration/1000).coerceAtLeast(1)+" 秒" else "图片 "+(index+1),fontSize=15.sp,fontWeight=FontWeight.SemiBold)
            Hint(attachmentSize(item.bytes)+if(item.video)if(item.sourceBytes>item.bytes)" · 已无损精简" else " · 保留原片" else "")
        }
        IconButton(onClick=onRemove,enabled=enabled){Icon(Icons.Outlined.Close,if(item.video)"移除视频" else "移除图片 "+(index+1))}
    }
}

@Composable private fun ColumnScope.Receipt(ticket:String,again:()->Unit,close:()->Unit){
    val clip=LocalClipboardManager.current
    var arrived by remember{mutableStateOf(false)}
    val zoom by animateFloatAsState(if(arrived)1f else .68f,spring(.5f,320f),label="送达")
    LaunchedEffect(ticket){arrived=true}
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
        Image(painterResource(R.drawable.egret_peek),null,Modifier.size(130.dp).scale(zoom))
        Text("小鹭收到啦！",fontFamily=Hand,fontSize=28.sp)
        Hint("反馈已送达开发团队。需要补充时，记得带上编号。",Modifier.padding(vertical=14.dp))
        TextButton(onClick={clip.setText(AnnotatedString(ticket))}){Text("#"+ticket);Spacer(Modifier.width(8.dp));Icon(Icons.Outlined.ContentCopy,"复制反馈编号",Modifier.size(18.dp))}
    }
    YellowButton("完成",onClick=close)
    TextButton(onClick=again,modifier=Modifier.align(Alignment.CenterHorizontally)){Text("再写一条")}
}
