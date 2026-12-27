<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue'
import {Activity,ChevronLeft,ChevronRight,Droplet,Search,TriangleAlert,X,Zap} from 'lucide-vue-next'
import {api,fullDate,RequestError} from './api'
import UtilityChart from './UtilityChart.vue'

type View='latest'|'history'|'rounds'
type Cursor={lastId:number,before?:string}
type Row={
 id:number,campus:number,block:string,floor:number,label:string,project:string,at:string|null,power:string|null,water:string|null,
 dp:string|null,dw:string|null,late:boolean,failures:number,active:boolean,activated:string|null,outcome:string,samples:number,compared:number
}
type Summary={
 rooms:number,directory:number,dwellings:number,sampled:number,fresh:number,failed:number,overdue:number,checkedAt:string,last:string|null,
 power:string|null,water:string|null,
 sync:{heartbeat:string|null,catalog:string|null,renewed:string|null,expires:string|null,renewRetry:string|null,hold:string|null,reason:string,interval:number,workers:number,requests:number,failed:number,limited:number,mean:number}
}
const props=defineProps<{csrf:string,updatedAt:string}>()
const emit=defineEmits<{expired:[],activity:[]}>()
const tabs:{key:View,text:string}[]=[{key:'latest',text:'各宿舍余量'},{key:'history',text:'余额流水'},{key:'rounds',text:'半小时汇总'}]
const reasons:Record<string,string>={limited:'上游限流',upstream:'上游异常',unavailable:'查询未成功',authorization:'续签失败',invalid:'读数无效'}
const summary=ref<Summary>(), rows=ref<Row[]>([]), view=ref<View>('latest')
const input=ref(''), search=ref(''), day=ref(''), late=ref(false), archive=ref(false)
const busy=ref(false), problem=ref(''), room=ref<Row>(), cursors=ref<Cursor[]>([{lastId:0}])
const page=computed(()=>cursors.value.length)
const shown=computed(()=>rows.value.slice(0,40))
let controller:AbortController|undefined
const status=computed(()=>{
 const s=summary.value
 if(!s?.sync.heartbeat)return '等待采集服务启动'
 const now=Date.parse(s.checkedAt)
 if(now-Date.parse(s.sync.heartbeat)>90000)return '采集服务心跳中断'
 if(s.sync.hold && Date.parse(s.sync.hold)>now)return (reasons[s.sync.reason]??'暂停采集')+'，预计 '+fullDate(s.sync.hold)+' 后重试'
 if(s.sync.renewRetry)return '续签暂未成功，预计 '+fullDate(s.sync.renewRetry)+' 后重试'
 if(!s.sync.expires||Date.parse(s.sync.expires)<=now)return '等待缴费会话续签'
 if(!s.sync.catalog||!s.directory)return '尚未导入宿舍目录'
 if(s.rooms*s.sync.interval>1800000)return '当前请求间隔无法在半小时内查完已激活表计'
 return s.overdue>0 ? s.overdue+' 块表已超过计划时间 5 分钟' : ''
})
function delta(n:string|null){return n==null?'—':Number(n)>0?'+'+n:n}
function format(n:string|null){
 if(n==null)return '—'
 const [integer,decimal]=n.split('.')
 return integer.replace(/\B(?=(?:\d{3})+(?!\d))/g,',')+(decimal?'.'+decimal:'')
}
async function fetchRows(){
 controller?.abort()
 const cur=new AbortController()
 controller=cur
 busy.value=true
 problem.value=''
 rows.value=[]
 const q={view:view.value,search:search.value,late:late.value,archive:archive.value,day:day.value,room:room.value?.id??0,...cursors.value[page.value-1]}
 try{
  const data=await api<{summary:Summary,items:Row[]}>('utilities/list',q,props.csrf,cur.signal)
  if(cur.signal.aborted)return
  summary.value=data.summary
  rows.value=data.items
  emit('activity')
 }catch(e){
  if(cur.signal.aborted)return
  if(e instanceof RequestError && e.status===401){emit('expired');return}
  problem.value='暂时无法读取宿舍水电数据。请检查服务与数据库连接后重试。'
 }finally{if(!cur.signal.aborted)busy.value=false}
}
function first(){
 cursors.value=[{lastId:0}]
 fetchRows()
}
function switchTo(key:View, selected?:Row){
 room.value=selected
 if(selected)window.scrollTo({top:0,behavior:'instant'})
 view.value=key
 day.value=''
 first()
}
function next(){
 const last=shown.value.at(-1)
 if(!last||rows.value.length<=40)return
 cursors.value.push({lastId:last.id??0,before:view.value==='latest'?undefined:last.at??undefined})
 fetchRows()
}
function previous(){
 if(page.value>1){cursors.value.pop();fetchRows()}
}
watch(()=>props.updatedAt,first,{immediate:true})
onUnmounted(()=>controller?.abort())
</script>

<template>
 <div class="utility">
  <section v-if="summary" class="panel coverage" aria-label="已激活表计概况">
   <div class="readings">
    <div class="reach">
     <span><Activity/>已激活表计 · 45 分钟内有读数</span>
     <strong>{{summary.fresh.toLocaleString()}} <small>/ {{summary.rooms.toLocaleString()}} 块表</small></strong>
     <small>目录共 {{summary.directory.toLocaleString()}} 块表，未激活的表不轮询</small>
     <progress v-if="summary.rooms" :value="summary.fresh" :max="summary.rooms||1" aria-label="采集覆盖率"></progress>
    </div>
    <div><span><Zap/>余电合计 · 度</span><strong>{{format(summary.power)}}</strong><small>只汇总已激活表计，含上次有效读数</small></div>
    <div><span><Droplet/>余水合计 · 吨</span><strong>{{format(summary.water)}}</strong><small>{{summary.dwellings}} 个房号 · 已采 {{summary.sampled}} 块表</small></div>
   </div>
   <div class="health">
    <span :class="{warn:status}"><TriangleAlert v-if="status"/>{{status||(summary.rooms?'按绑定轮询':'待命 · 会话有效')}}</span>
    <small>最近续签 {{fullDate(summary.sync.renewed)}}</small>
    <small>会话到期 {{fullDate(summary.sync.expires)}}</small>
    <small v-if="summary.rooms">最近采集 {{fullDate(summary.last)}}</small>
    <small>目录更新 {{fullDate(summary.sync.catalog)}}</small>
    <small v-if="summary.rooms&&summary.sync.interval">请求间隔 ≥ {{summary.sync.interval}} ms · 最多 {{summary.sync.workers}} 个在途请求</small>
    <small v-if="summary.sync.requests">本次运行 {{summary.sync.requests.toLocaleString()}} 次请求 · 平均 {{summary.sync.mean}} ms · 失败 {{summary.sync.failed}} 次，其中限流 {{summary.sync.limited}} 次</small>
    <button v-if="summary.failed" class="link" @click="late=true;input=search='';switchTo('latest')">{{summary.failed}} 块表待重试 <ChevronRight/></button>
   </div>
  </section>
  <UtilityChart :csrf="csrf" :updated-at="updatedAt" :selected="room" @expired="emit('expired')" @activity="emit('activity')"/>
  <section class="panel meterRecords" :aria-busy="busy">
   <div class="toolbar">
    <div class="tabs">
     <button v-for="t in tabs" :key="t.key" :aria-pressed="view===t.key" @click="switchTo(t.key)">{{t.text}}</button>
    </div>
    <form v-if="view==='latest'" class="meterFilters" @submit.prevent="search=input.trim();first()">
     <label><input type="checkbox" v-model="late" @change="first">仅看异常</label>
     <label><input type="checkbox" v-model="archive" @change="first">含未激活和已停用</label>
     <div class="input search"><input v-model="input" type="search" aria-label="搜索宿舍" placeholder="校区、楼栋或房号" maxlength="48">
      <button type="submit" class="icon" aria-label="查询宿舍"><Search/></button>
     </div>
    </form>
    <div v-else class="meterFilters">
     <input type="date" aria-label="按日期查询" v-model="day" @change="first">
     <button class="plain" v-if="day" @click="day='';first()">全部日期</button>
    </div>
   </div>
   <div v-if="view==='history'" class="description">
    <button v-if="room" class="outlined" @click="switchTo('history')">{{room.label}} · {{room.project}} <X/></button>
    <small>{{room?'本宿舍':'全校'}}历次采集按时间倒序排列。变化量与上次有效读数比较，不能区分充值和实际用量。</small>
   </div>
   <small class="description" v-if="view==='rounds'">按每半小时内成功采集的读数求和。净变化只统计有上次读数的表计，当前时段仍在采集。</small>
   <div v-if="problem" class="blank" role="alert"><p>{{problem}}</p><button class="outlined" @click="fetchRows">重试</button></div>
   <div v-else-if="busy" class="blank" role="status">正在读取水电记录…</div>
   <div v-else-if="!shown.length" class="blank" role="status">
    <h3>{{!summary?.rooms&&view==='latest'&&!archive?'暂无已激活的宿舍':'没有符合条件的记录'}}</h3>
    <p>{{!summary?.rooms&&view==='latest'&&!archive?'首次绑定会启动轮询。可勾选「含未激活和已停用」查看旧读数。':'请调整日期或筛选条件。'}}</p>
   </div>
   <table v-else>
    <thead><tr>
     <th>{{view==='rounds'?'时段起点':view==='latest'?'宿舍与表计':'宿舍与采集时间'}}</th>
     <th>余电 · 度</th><th>余水 · 吨</th>
     <th v-if="view==='latest'">最近采集</th>
     <th>{{view==='rounds'?'有效 / 可比较':'采集状态'}}</th>
    </tr></thead>
    <tbody><tr v-for="r in shown" :key="(r.id||0)+'-'+r.at">
     <td class="location">
      <template v-if="view==='rounds'">{{fullDate(r.at)}}</template>
      <template v-else>
       <button v-if="!room" class="link" @click="switchTo('history',r)">{{r.label}} <ChevronRight/></button>
       <strong v-else>{{r.label}}</strong>
       <small>{{r.project}}<template v-if="view==='history'"> · {{fullDate(r.at)}}</template></small>
      </template>
     </td>
     <td v-for="key in (['power','water'] as const)" :key="key" class="amount" :class="{negative:Number(r[key])<0}">
      <span>{{format(r[key])}}<i>{{key==='power'?' 度':' 吨'}}</i></span>
      <small v-if="view!=='latest'">变化 {{delta(key==='power'?r.dp:r.dw)}}</small>
     </td>
     <td v-if="view==='latest'" class="date">{{r.at?fullDate(r.at):'待首次采集'}}</td>
     <td class="state">
      <span v-if="view==='rounds'">{{r.samples}} / {{r.compared}} 块</span>
      <span v-else-if="view==='history'" :class="{issue:r.outcome!=='ok'}">{{r.outcome==='ok'?'成功':reasons[r.outcome]||'未成功'}}</span>
      <span v-else :class="{issue:!r.active||!r.activated||r.late||r.failures}">{{!r.active?'已停用':!r.activated?'未激活':r.failures?'待重试':!r.at?'等待中':r.late?'更新延迟':'正常'}}</span>
     </td>
    </tr></tbody>
   </table>
   <div class="foot" v-if="!busy&&(page>1||shown.length)">
    <small>第 {{page}} 页 · 本页 {{shown.length}} 条</small>
    <button class="outlined" :disabled="page<=1" @click="previous"><ChevronLeft/>上一页</button>
    <button class="outlined" :disabled="rows.length<=40" @click="next">下一页<ChevronRight/></button>
   </div>
  </section>
 </div>
</template>

<style scoped>
.utility{display:grid;gap:16px;min-width:0;grid-template-columns:minmax(0,1fr)}
.readings{display:grid;grid-template-columns:1.1fr 1fr 1fr;gap:24px}
.readings>div{display:grid;align-content:start;gap:5px;min-width:0}
.readings>div+div{border-left:1px solid var(--line);padding-left:24px}
.readings span,.health span,.health,.meterFilters,.toolbar,.meterFilters label,.foot,.description{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.readings span{color:var(--muted);font-weight:550}.readings svg{color:var(--tide)}
.readings strong{font-size:clamp(19px,2vw,26px);letter-spacing:-.03em;overflow-wrap:anywhere}.readings strong small{display:inline;letter-spacing:0}
progress{height:7px;accent-color:var(--green);border:0;width:100%;margin-top:5px;border-radius:5px;overflow:hidden}
progress::-webkit-progress-bar{background:var(--line)}progress::-webkit-progress-value{background:var(--green)}
.health{border-top:1px solid var(--line);margin-top:16px;padding-top:12px;gap:8px 18px}
.health span,.state span{color:var(--green);font-size:13px;font-weight:600}
.health .warn,.state .issue{color:var(--amber)}.health button{min-height:30px;padding:0}
.toolbar{justify-content:space-between;margin-bottom:16px;gap:12px}.meterFilters{gap:12px}.meterFilters label{color:var(--muted);font-size:13px;cursor:pointer}
.meterFilters input[type=checkbox]{appearance:auto;min-height:0;width:16px;height:16px;accent-color:var(--tide);padding:0;margin:0}
.meterFilters input[type=date]{max-width:178px;padding:6px 10px;min-height:42px}
.meterFilters .search{padding-right:2px;width:220px}.search input{min-width:0}.search .icon{flex:none}
.description{margin:0 0 14px}.description button{white-space:normal;text-align:left}
table{width:100%;border-collapse:collapse;font-size:14px}
th,td{text-align:left;padding:12px 10px;border-bottom:1px solid var(--line)}
th{background:var(--field);font-weight:500;color:var(--muted);font-size:13px}
th:nth-child(2),th:nth-child(3),.amount{text-align:right}
th:last-child,.state{text-align:right}.state span{padding:4px 8px;background:var(--mint);border-radius:6px}
.state .issue{background:var(--sand)}.location{overflow-wrap:anywhere}.location button{padding:0;min-height:32px;text-align:left;justify-content:flex-start}
.amount{font-weight:650;overflow-wrap:anywhere}.amount i{display:none;font-style:normal}.negative{color:var(--red)}.date{color:var(--muted);font-size:13px}
.foot{justify-content:flex-end;margin-top:16px}.foot small{margin-right:auto}
.blank{display:grid;place-items:center;align-content:center;gap:10px;text-align:center;min-height:200px;color:var(--muted)}
@media(max-width:1000px){
 .readings{gap:14px}.readings>div+div{padding-left:14px}
 th,td{padding:10px 6px}.state span{white-space:nowrap}
}
@media(max-width:800px){
 .readings{grid-template-columns:1fr 1fr}.readings .reach{grid-column:1/-1}.readings>div+div{padding:0;border-left:0}
 .readings small,.health small{font-size:12px}.health{gap:6px 12px}
 .meterFilters,.meterFilters .search{width:100%}.meterFilters .search{flex:1 1 200px}
 table,tbody{display:block}thead{display:none}tr{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);padding:12px 0;gap:8px;border-top:1px solid var(--line)}
 td{display:block;border:0;padding:0}.location{grid-column:1/-1}.date{grid-column:1;align-self:center}
 .amount{text-align:left;font-size:16px}.amount i{display:inline;font-size:13px}.state{text-align:left}.date+.state{text-align:right}
 .foot button{padding:7px;font-size:13px}.foot{gap:4px}.foot small{font-size:12px}
}
</style>
