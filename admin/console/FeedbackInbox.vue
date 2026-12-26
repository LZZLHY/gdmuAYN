<script setup lang="ts">
import {computed, onUnmounted, ref, watch} from 'vue'
import {Bug, Lightbulb, Inbox, Search, Paperclip, FileVideo, Image, LoaderCircle, Download, Trash2, X, ArrowLeft, Check} from 'lucide-vue-next'
import {api, RequestError, fullDate, stamp} from './api'
import Pager from './Pager.vue'

const props=defineProps<{csrf:string,updatedAt:string}>()
const emit=defineEmits<{expired:[],activity:[]}>()
const kinds={issue:'问题反馈',idea:'功能建议'}
const states={new:'待处理',working:'处理中',done:'已解决',archived:'已归档'}
type Stage=keyof typeof states
type Media={slot:number,type:'video/mp4'|'image/jpeg'|'image/png',bytes:number}
type Ticket={id:string,kind:keyof typeof kinds,state:Stage,message:string,note:string,contact:string,
  revision:number,version:string,created:string,changed:string,files:Media[]}
type InboxData={items:Ticket[],unread:number,total:number,used:number}
const box=ref<InboxData>({items:[],unread:0,total:0,used:0})
const kind=ref(''),filter=ref(''),input=ref(''),search=ref(''),offset=ref(0)
const picked=ref<Ticket>(),note=ref(''),stage=ref<Stage>('new'),file=ref<Media>()
const pending=ref(false),saving=ref(false),loadingFile=ref(false),error=ref(''),success=ref(''),confirm=ref(false)
const preview=ref(''),unsupported=ref(false),showDetail=ref(false)
const dirty=computed(()=>picked.value&&(note.value!==picked.value.note||stage.value!==picked.value.state))
let listJob:AbortController|undefined,mediaJob:AbortController|undefined
const lifetime=new AbortController()
const label=(f:Media)=>f.type==='video/mp4'?'视频':'图片 '+(f.slot+1)
const bytes=(n:number)=>n>=1000000?(n/1000000).toFixed(1)+' MB':Math.ceil(n/1000)+' KB'
function clearMedia(){
 mediaJob?.abort();loadingFile.value=false
 if(preview.value)URL.revokeObjectURL(preview.value)
 file.value=undefined;preview.value='';unsupported.value=false
}
function select(t?:Ticket,show=true){
 if(dirty.value&&picked.value?.id!==t?.id&&!window.confirm('放弃当前未保存的备注和状态？'))return
 clearMedia();picked.value=t;stage.value=t?.state??'new';note.value=t?.note??'';confirm.value=false
 showDetail.value=show&&!!t
}
function report(e:unknown){
 if(e instanceof RequestError && e.status===401){emit('expired');return}
 error.value=e instanceof RequestError?e.message:'操作未完成，请检查网络后再试。'
}
async function load(){
 if(saving.value)return
 listJob?.abort()
 const job=listJob=new AbortController()
 pending.value=true;error.value=''
 try{
  const data=await api<InboxData>('feedback/list',{kind:kind.value,state:filter.value,search:search.value,page:offset.value},props.csrf,job.signal)
  if(job.signal.aborted)return
  box.value=data;emit('activity')
  if(!data.items.length&&offset.value>0){offset.value--;return}
  const active=data.items.find(t=>t.id===picked.value?.id)
  if(dirty.value){
   if(!active||active.revision!==picked.value?.revision)error.value='列表已变化，当前编辑仍保留。请先保存或取消修改。'
  }else select(active??data.items[0],showDetail.value&&!!active)
 }catch(e){if(!job.signal.aborted)report(e)}
 finally{if(!job.signal.aborted)pending.value=false}
}
function undo(){const t=picked.value;if(t){stage.value=t.state;note.value=t.note};confirm.value=false;void load()}
function submitSearch(){search.value=input.value.trim();offset.value=0}
async function change(remove=false){
 const t=picked.value
 if(!t||saving.value||pending.value)return
 saving.value=true;error.value=success.value=''
 try{
  const body={id:t.id,revision:t.revision,...(remove?{confirm:t.id}:{state:stage.value,note:note.value.trim()})}
  await api('feedback/'+(remove?'delete':'update'),body,props.csrf,lifetime.signal)
  if(lifetime.signal.aborted)return
  emit('activity');success.value=remove?'反馈及附件已删除。':'状态和内部备注已保存。'
  confirm.value=false
  if(remove){picked.value=undefined;select(undefined,false)}
  else{t.note=note.value=note.value.trim();t.state=stage.value;t.revision++}
  saving.value=false;await load()
 }catch(e){if(!lifetime.signal.aborted)report(e)}
 finally{saving.value=false}
}
async function open(f:Media){
 if(!picked.value)return
 clearMedia();error.value='';file.value=f
 const job=mediaJob=new AbortController()
 loadingFile.value=true
 const timeout=window.setTimeout(()=>job.abort('timeout'),365000)
 try{
  const response=await fetch('/api/feedback/media',{method:'POST',credentials:'same-origin',redirect:'error',cache:'no-store',
    headers:{'Content-Type':'application/json','X-Console-Client':'1','X-CSRF-Token':props.csrf},
    body:JSON.stringify({id:picked.value.id,slot:f.slot}),signal:job.signal})
  if(response.status===401){emit('expired');return}
  if(!response.ok||response.headers.get('content-type')!==f.type)throw new Error()
  const blob=await response.blob()
  if(blob.size!==f.bytes)throw new Error()
  if(!job.signal.aborted){preview.value=URL.createObjectURL(blob);emit('activity')}
 }catch{if(!job.signal.aborted||job.signal.reason==='timeout')error.value='附件加载失败，请重试或刷新列表。'}
 finally{clearTimeout(timeout);if(job===mediaJob)loadingFile.value=false}
}
watch([kind,filter,search],()=>{offset.value=0;success.value=''})
watch([kind,filter,search,offset,()=>props.updatedAt],load,{immediate:true})
onUnmounted(()=>{listJob?.abort();lifetime.abort();clearMedia()})
</script>
<template>
<section class="feedback">
 <div class="toolsLine">
  <div class="tabs"><button v-for="(name,key) in {'':'全部',...kinds}" :key="key" :aria-pressed="kind===key" @click="kind=key" :disabled="saving">{{name}}</button></div>
  <select v-model="filter" aria-label="处理状态筛选" :disabled="saving"><option value="">全部状态</option><option v-for="(v,k) in states" :value="k" :key="k">{{v}}</option></select>
  <form class="input search" @submit.prevent="submitSearch"><Search/><input type="search" v-model="input" maxlength="80" aria-label="搜索反馈" placeholder="内容、编号、版本或内部备注" @search="submitSearch"><button class="link" :disabled="saving">搜索</button></form>
 </div>
 <p v-if="error" class="message" role="alert">{{error}} <button class="link" @click="load">刷新</button></p>
 <p v-else-if="success" class="saved" role="status"><Check/>{{success}}</p>
 <div class="mail" :class="{reading:showDetail}">
  <section class="panel queue">
   <div class="queueTitle"><h2>反馈收件箱</h2><span class="count">{{box.unread}} 待处理</span><LoaderCircle v-if="pending" class="spin"/></div>
   <div class="empty" v-if="!box.items.length"><Inbox/>{{pending?'正在收件…':filter||search||kind?'没有符合条件的反馈':'还没有收到反馈'}}</div>
   <button v-for="t in box.items" class="letter" :key="t.id" :aria-pressed="picked?.id===t.id" :disabled="saving" @click="select(t)">
    <span class="line"><span class="type" :class="t.kind"><component :is="t.kind==='idea'?Lightbulb:Bug"/>{{kinds[t.kind]}}</span><time>{{stamp(t.created)}}</time></span>
    <strong>{{t.message}}</strong>
    <span class="line meta"><span class="state" :class="t.state">{{states[t.state]}}</span><span>v{{t.version}}</span><span v-if="t.files.length"><Paperclip/>{{t.files.length}}</span></span>
   </button>
   <Pager :total="box.total" :size="15" v-model="offset"/>
   <small class="quota">附件共 {{bytes(box.used)}} / 2 GB</small>
  </section>
  <article class="panel detail" v-if="picked">
   <button class="link back" @click="showDetail=false"><ArrowLeft/>返回收件箱</button>
   <header class="line"><span class="type" :class="picked.kind"><component :is="picked.kind==='idea'?Lightbulb:Bug"/>{{kinds[picked.kind]}}</span><span class="state" :class="picked.state">{{states[picked.state]}}</span></header>
   <h2 class="letterBody">{{picked.message}}</h2>
   <div class="facts"><span>{{fullDate(picked.created)}}</span><span>Android {{picked.version}}</span><code>#{{picked.id}}</code></div>
   <p class="contact" v-if="picked.contact">联系信息　{{picked.contact}}</p>
   <div class="files" v-if="picked.files.length">
    <button v-for="f in picked.files" :key="f.slot" class="outlined" :aria-pressed="file?.slot===f.slot" @click="open(f)"><component :is="f.type==='video/mp4'?FileVideo:Image"/>{{label(f)}} <small>{{bytes(f.bytes)}}</small></button>
   </div>
   <div v-if="file" class="viewer">
    <div class="line"><a v-if="preview" class="link" :href="preview" :download="'feedback-'+picked.id+'-'+file.slot+'.'+file.type.split('/')[1]"><Download/>保存原附件</a><span v-else>{{loadingFile?'加载中…':'附件未载入'}}</span><button class="icon" aria-label="关闭附件" @click="clearMedia"><X/></button></div>
    <template v-if="preview">
     <video v-if="file.type==='video/mp4'" :src="preview" controls playsinline preload="metadata" @error="unsupported=true"/>
     <img v-else :src="preview" alt="用户随反馈提交的图片" @error="unsupported=true">
     <p v-if="unsupported">浏览器无法预览，请保存后使用本地播放器或看图工具打开。</p>
    </template>
   </div>
   <div class="line process"><h2>处理进度</h2><small v-if="picked.revision>1">更新于 {{fullDate(picked.changed)}}</small></div>
   <div class="stages"><button v-for="(value,k) in states" :key="k" :aria-pressed="stage===k" @click="stage=k" :disabled="saving">{{value}}</button></div>
   <label>内部备注 <small>仅管理员可见</small><textarea v-model="note" rows="4" maxlength="1000" :disabled="saving" placeholder="记录复现步骤、处理结论或计划版本…"/></label>
   <div class="line" v-if="!confirm"><button class="plain delete" :disabled="saving" @click="confirm=true"><Trash2/>删除</button><div class="buttons"><button v-if="dirty" class="outlined" @click="undo" :disabled="saving">取消修改</button><button class="primary" :disabled="!dirty||pending||saving" @click="change()">{{saving?'正在保存…':'保存处理结果'}}</button></div></div>
   <div v-else class="remove"><p>永久删除这条反馈及其 {{picked.files.length}} 个附件？此操作无法撤销。</p><div class="buttons"><button class="outlined" :disabled="saving" @click="confirm=false">取消</button><button class="danger" :disabled="saving" @click="change(true)">确认删除</button></div></div>
  </article>
  <article v-else class="panel empty placeholder"><Inbox/>选择一条反馈查看正文和附件</article>
 </div>
</section>
</template>
<style scoped>
.feedback{min-width:0}.toolsLine,.line,.type,.meta>span,.queueTitle,.saved,.stages,.files{display:flex;align-items:center;gap:8px}.toolsLine,.files,.stages,.line{flex-wrap:wrap}.toolsLine{gap:12px;margin-bottom:18px}.toolsLine select{width:auto;min-height:42px}.search{flex:1;min-width:240px;max-width:460px;margin-left:auto}.search button{flex-shrink:0}
.mail{display:grid;grid-template-columns:minmax(280px,35%) minmax(0,1fr);gap:18px;align-items:start}.queue,.detail{min-width:0}.queue{padding:0;overflow:hidden}.queueTitle{padding:18px 20px}.count,.state{border-radius:7px;font-size:12px;background:var(--paper);color:var(--muted);padding:3px 8px}.count,.new{color:var(--amber);background:var(--sand)}.working{background:var(--sky);color:var(--tide)}.done,.saved{color:var(--green);background:var(--mint)}
.letter{display:grid;grid-template-columns:minmax(0,1fr);gap:9px;text-align:left;width:100%;padding:16px 20px;border-radius:0;border:0;border-top:1px solid var(--line);background:var(--sheet)}.letter:hover{background:var(--field)}.letter[aria-pressed=true]{background:var(--wash);box-shadow:inset 3px 0 var(--tide)}.letter strong{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere;line-height:1.6;font-weight:550}.line{justify-content:space-between}.meta{justify-content:flex-start;font-size:12px;color:var(--muted);gap:14px}.type{font-size:13px;font-weight:600;color:var(--tide)}.issue{color:var(--red)}.type svg,.meta svg{height:15px;width:15px}time,.facts,.quota{font-size:12px;color:var(--muted)}.queue :deep(.pager){padding-inline:20px}.quota{display:block;padding:0 20px 14px}.detail{position:sticky;top:82px;padding:24px;overflow-wrap:anywhere}.detail .letterBody{white-space:pre-wrap;font-size:17px;font-weight:550;line-height:1.8;margin:18px 0}.facts{display:flex;gap:7px 14px;flex-wrap:wrap}.contact{padding-top:14px}.files{margin-top:18px}.files button[aria-pressed=true],.stages button[aria-pressed=true]{background:var(--sky);border-color:var(--tide);color:var(--tide)}.viewer{background:var(--field);margin-top:10px;padding:10px;border-radius:12px}.viewer img,.viewer video{width:100%;max-height:56vh;object-fit:contain;display:block}.process{padding-top:22px;border-top:1px solid var(--line);margin-top:24px}.stages{margin:16px 0 20px}.stages button{padding:8px 13px;background:var(--sheet);border:1px solid var(--line);border-radius:10px}.detail label{display:block;font-weight:550}.detail textarea{display:block;margin:8px 0 16px;font-weight:400;resize:vertical}.delete{color:var(--red)}.remove{padding:14px;border-radius:10px;background:var(--blush)}.remove p{margin-bottom:12px}.saved{margin-bottom:14px;padding:10px 15px;border-radius:12px}.back{display:none}.placeholder{min-height:340px}
@media(max-width:1000px){.mail{grid-template-columns:minmax(0,1fr)}.detail,.placeholder,.reading .queue{display:none}.reading .detail{display:block;position:static;padding:18px}.back{display:inline-flex;margin-bottom:18px}.search{margin:0;max-width:none}.toolsLine{gap:8px}.letter{padding:14px 16px}}
</style>
