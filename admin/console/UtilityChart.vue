<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue'
import {ChevronRight,Droplet,LineChart,MapPinned,Zap} from 'lucide-vue-next'
import {api,RequestError,stamp,fullDate} from './api'

type Level={id:number,campus:string,block:string,floor:number,meters:number,units:number,np?:number,nw?:number}
type Meter={id:number,activated:string|null,name:string,dwelling:string,building:string,floor:number,project:string,at:string|null,power:string|null,water:string|null,dp:string|null,dw:string|null}
type Point={at:string,observed?:string,samples:number,compared:number,power:number|null,water:number|null,np?:number,nw?:number,cp?:number,cw?:number,dp:number|null,dw:number|null}
type Chart={menu:Level[],rooms:Meter[],series:Point[],since:string,until:string}
const props=defineProps<{csrf:string,updatedAt:string,selected?:{id:number,campus:number,block:string,floor:number}}>()
const emit=defineEmits<{expired:[],activity:[]}>()
const campus=ref(0), block=ref(''), floor=ref(-1), room=ref(0), days=ref(1),day=ref('')
const data=ref<Chart>(),loading=ref(false),error=ref(false)
const combined=ref(false)
const metric=ref<'power'|'water'>('power'),changes=ref(false),cursor=ref<number>()
const unit=computed(()=>metric.value==='power'?'度':'吨')
const levels=computed(()=>data.value?.menu??[])
const campuses=computed(()=>Array.from(new Map(levels.value.map(m=>[m.id,m.campus]))))
const blocks=computed(()=>[...new Set(levels.value.filter(m=>m.id===campus.value).map(m=>m.block))].sort((a,b)=>a.localeCompare(b,'zh-CN',{numeric:true})))
const floors=computed(()=>levels.value.filter(m=>m.id===campus.value&&m.block===block.value))
const rooms=computed(()=>data.value?.rooms??[])
const siblings=computed(()=>rooms.value.filter(m=>m.dwelling===activeRoom.value?.dwelling))
const total=computed(()=>room.value?(combined.value?siblings.value.filter(m=>m.project.includes(metric.value==='power'?'电':'水')).length:1):levels.value.filter(m=>(!campus.value||m.id===campus.value)&&(!block.value||m.block===block.value)&&(floor.value<0||m.floor===floor.value)).reduce((n,m)=>n+(m[metric.value==='power'?'np':'nw']??m.meters),0))
const series=computed(()=>data.value?.series??[])
const active=computed(()=>series.value[cursor.value??series.value.length-1])
const activeRoom=computed(()=>rooms.value.find(m=>m.id===room.value))
const applicable=computed(()=>!activeRoom.value||combined.value||activeRoom.value.project.includes(metric.value==='power'?'电':'水'))
function value(p:Point){return changes.value?(metric.value==='power'?p.dp:p.dw):p[metric.value]}
function fmt(n:number|null|undefined,signed=false){
 if(n==null)return '—'
 return (signed&&n>0?'+':'')+n.toLocaleString('zh-CN',{maximumFractionDigits:6})
}
const nums=computed(()=>series.value.map(value).filter((n):n is number=>n!=null))
const range=computed(()=>{
 let lo=Math.min(...nums.value),hi=Math.max(...nums.value)
 if(!Number.isFinite(lo))return [0,1]
 if(changes.value){lo=Math.min(0,lo);hi=Math.max(0,hi)}
 const margin=(hi-lo||Math.max(Math.abs(hi)*.05,1))*.12
 return [lo-margin,hi+margin]
})
const ticks=computed(()=>Array.from({length:5},(_,i)=>range.value[1]-i*(range.value[1]-range.value[0])/4))
const x=(p:Point)=>data.value?8+984*(Date.parse(p.at)-Date.parse(data.value.since))/(Date.parse(data.value.until)-Date.parse(data.value.since)-1800000):8
const y=(n:number)=>200*(range.value[1]-n)/(range.value[1]-range.value[0])
const line=computed(()=>{
 let path='',prev=0,previousCount=-1
 for(const p of series.value){
  const n=value(p)
  if(n==null){prev=0;continue}
  const at=Date.parse(p.at)
  const count=metric.value==='power'?p.np??p.samples:p.nw??p.samples
  // Avoid a fictitious drop between a full-campus series and a few activated rooms.
  path+=(prev&&at-prev===1800000&&previousCount===count?'L':'M')+x(p).toFixed(2)+' '+y(n).toFixed(2)+' '
  prev=at;previousCount=count
 }
 return path
})
const axis=computed(()=>{
 if(!data.value)return []
 const start=Date.parse(data.value.since),end=Date.parse(data.value.until)-1800000
 return [0,.25,.5,.75,1].map(k=>{
  const d=new Date(start+Math.round(k*(end-start)/1800000)*1800000)
  return days.value===1?stamp(d.toISOString()).slice(-5):stamp(d.toISOString()).slice(0,5)
 })
})
function pick(e:PointerEvent){
 const box=(e.currentTarget as HTMLElement).getBoundingClientRect()
 const target=(e.clientX-box.left)*1000/box.width
 let dist=Infinity
 series.value.forEach((p,i)=>{const d=Math.abs(x(p)-target);if(d<dist){cursor.value=i;dist=d}})
}
function step(by:number){cursor.value=Math.max(0,Math.min(series.value.length-1,(cursor.value??series.value.length-1)+by))}
let ctrl:AbortController|undefined
async function load(){
 ctrl?.abort()
 const job=new AbortController();ctrl=job
 loading.value=true;error.value=false;cursor.value=undefined
 try{
  const next=await api<Chart>('utilities/chart',{campus:campus.value,block:block.value,floor:floor.value,room:room.value,combined:combined.value,days:days.value,day:day.value},props.csrf,job.signal)
  if(job.signal.aborted)return
  data.value=next
  if(!applicable.value)metric.value=metric.value==='power'?'water':'power'
  emit('activity')
 }catch(e){
  if(job.signal.aborted)return
  if(e instanceof RequestError&&e.status===401)emit('expired')
  else error.value=true
 }finally{if(!job.signal.aborted)loading.value=false}
}
function resetFrom(level:number){
 combined.value=false
 if(level<1)campus.value=0
 if(level<2)block.value=''
 if(level<3)floor.value=-1
 if(level<4)room.value=0
 load()
}
function selectMeter(id:number){combined.value=false;room.value=room.value===id?0:id;load()}
watch(()=>props.selected,v=>{
 combined.value=false
 campus.value=v?.campus??0;block.value=v?.block??'';floor.value=v?.floor??-1;room.value=v?.id??0
 load()
},{immediate:true})
watch(()=>props.updatedAt,load)
onUnmounted(()=>ctrl?.abort())
</script>

<template>
 <section class="panel chartBox" aria-label="水电变化图" :aria-busy="loading" :class="{water:metric==='water'}">
  <div class="chartHead">
   <h2><LineChart/>余量趋势</h2>
   <div class="period">
    <div class="tabs"><button v-for="n in [1,7,30]" :key="n" :aria-pressed="days===n" @click="days=n;day='';load()">{{n===1?'24 小时':n+' 天'}}</button></div>
    <input type="date" v-model="day" aria-label="图表截至日期" title="留空显示最近数据" @change="load">
   </div>
  </div>
  <div class="scope">
   <select v-model="campus" aria-label="选择校区" @change="resetFrom(1)">
    <option :value="0">全校</option><option v-for="[id,name] in campuses" :key="id" :value="id">{{name}}</option>
   </select>
   <ChevronRight/>
   <select v-model="block" aria-label="选择楼栋" :disabled="!campus" @change="resetFrom(2)">
    <option value="">全部楼栋</option><option v-for="b in blocks" :key="b">{{b}}</option>
   </select>
   <ChevronRight/>
   <select v-model="floor" aria-label="选择楼层" :disabled="!block" @change="resetFrom(3)">
    <option :value="-1">全部楼层</option><option v-for="f in floors" :key="f.floor" :value="f.floor">{{f.floor?f.floor+' 层':'楼层未识别'}}</option>
   </select>
   <ChevronRight/>
   <select v-model="room" aria-label="选择宿舍表计" :disabled="!block" @change="combined=false;load()">
    <option :value="0">全部宿舍</option><option v-for="m in rooms" :key="m.id" :value="m.id">{{m.name}} · {{m.building.includes('空调')?'空调':m.project}}</option>
   </select>
   <button v-if="campus" class="plain" @click="resetFrom(0)">回到全校</button>
  </div>
  <div class="tabs groupMeters" v-if="room&&siblings.length>1">
   <button :aria-pressed="!combined" @click="combined=false;load()">选中表计</button>
   <button :aria-pressed="combined" @click="combined=true;load()">同房号合计 · {{siblings.length}} 块表</button>
  </div>
  <div class="chartHead switches">
   <div class="tabs"><button :aria-pressed="metric==='power'" @click="metric='power'"><Zap/>余电 · 度</button><button :aria-pressed="metric==='water'" @click="metric='water'"><Droplet/>余水 · 吨</button></div>
   <div class="tabs"><button :aria-pressed="!changes" @click="changes=false">余量</button><button :aria-pressed="changes" @click="changes=true">净变化</button></div>
  </div>
  <div v-if="error" role="alert" class="chartEmpty">暂时无法读取图表。<button class="outlined" @click="load">重试图表</button></div>
  <div v-else-if="loading" class="chartEmpty" role="status">正在汇总读数…</div>
  <div v-else-if="!nums.length" class="chartEmpty">{{!applicable?'所选表计不提供这一项。':changes?'还没有可比较的两次读数。':'这个范围暂时没有有效读数。'}}</div>
  <template v-else>
   <div class="readout" v-if="active">
    <strong>{{fmt(value(active),changes)}} <small>{{unit}}</small></strong>
    <span>{{fullDate(active.observed||active.at)}}{{active.observed?' 采集':' 起半小时'}}</span>
    <small>采到 {{(metric==='power'?active.np:active.nw)??active.samples}} 块 · 目录 {{total}} 块 · 可比较 {{(metric==='power'?active.cp:active.cw)??active.compared}} 块</small>
   </div>
   <div class="plot">
    <div class="labels"><span v-for="n in ticks" :key="n">{{Number(n.toPrecision(5)).toLocaleString('zh-CN',{maximumFractionDigits:6})}}</span></div>
    <div class="scrub" role="slider" aria-label="按时间查看读数" :aria-valuemin="1" :aria-valuemax="series.length" :aria-valuenow="(cursor??series.length-1)+1" :aria-valuetext="active?fullDate(active.at)+' '+fmt(value(active))+unit:''" tabindex="0"
      @pointerdown="pick" @pointermove="pick" @keydown.left.prevent="step(-1)" @keydown.right.prevent="step(1)" @keydown.home.prevent="cursor=0" @keydown.end.prevent="cursor=series.length-1">
     <svg viewBox="0 0 1000 200" preserveAspectRatio="none" aria-hidden="true">
      <line v-for="i in [0,50,100,150,200]" :key="i" x1="0" x2="1000" :y1="i" :y2="i" stroke="var(--line)" vector-effect="non-scaling-stroke"/>
      <line v-if="changes" x1="0" x2="1000" :y1="y(0)" :y2="y(0)" stroke="var(--faint)" stroke-dasharray="4 5"/>
      <path :d="line" fill="none" stroke="currentColor" stroke-width="2.5" vector-effect="non-scaling-stroke" stroke-linecap="round" stroke-linejoin="round"/>
      <template v-for="p in series" :key="p.at">
       <circle v-if="value(p)!=null && (series.length<=60 || !line.includes('L'))" :cx="x(p)" :cy="y(value(p)!)" r="3" fill="currentColor"/>
      </template>
      <g v-if="active">
       <line :x1="x(active)" :x2="x(active)" y1="0" y2="200" stroke="currentColor" stroke-dasharray="3 4"/>
       <circle v-if="value(active)!=null" :cx="x(active)" :cy="y(value(active)!)" r="6" fill="var(--sheet)" stroke="currentColor" stroke-width="3" vector-effect="non-scaling-stroke"/>
      </g>
     </svg>
    </div>
    <div class="axis"><span v-for="(tick,i) in axis" :key="i">{{tick}}</span></div>
   </div>
   <small class="explanation">{{changes?'每块表与前一次有效读数相减后求和，首次读数不计。':'每半小时汇总实际采到的表计，未采到的不会补零。'}}{{room?'':'仅轮询已激活表计。采样表数变化时曲线断开，避免把范围变化误认为消耗。'}}{{day?'截至所选日期。':'图中保留以前的记录。'}}</small>
  </template>
  <div v-if="block&&floor>=0&&rooms.length&&!loading&&!error" class="floorMap">
   <div class="chartHead"><h3><MapPinned/>楼层表计</h3><small>点选查看单表 · {{changes?'最近一次净变化':'最新余量'}}（{{unit}}）</small></div>
   <div class="tiles">
    <button v-for="m in rooms" :key="m.id" :aria-pressed="activeRoom?.id===m.id" :title="m.project+' · '+fullDate(m.at)" @click="selectMeter(m.id)"
     :class="{unread:!m.at||!m.activated,low:!!m.activated&&Number(m[metric])<0}">
     <span>{{m.name.replace(/^.*[楼栋]/,'')}}{{m.building.includes('空调')?' · 空调':''}}</span>
     <small v-if="!m.activated">未激活</small>
     <strong>{{changes?(metric==='power'?m.dp:m.dw)??'—':m[metric]??'—'}}</strong>
    </button>
   </div>
  </div>
 </section>
</template>

<style scoped>
.groupMeters{margin-bottom:8px}.chartBox{--series:var(--tide);min-width:0}.chartBox.water{--series:var(--green)}
.chartHead,.period,.scope,.readout,h2,h3,.axis{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.chartHead,.axis{justify-content:space-between}.chartHead h2 svg,.chartHead h3 svg{color:var(--series)}
.period input,.scope select{min-height:40px;height:40px;width:auto;max-width:100%;min-width:0;border-radius:10px;padding:6px 12px;font-size:13px}
.scope{border-block:1px solid var(--line);padding-block:14px;margin-block:14px;gap:8px}
.scope select{flex:1 1 108px}.scope select:last-of-type{flex:1.6 1 150px}.scope svg{color:var(--faint);width:15px}
.scope select:disabled{opacity:.65}.switches .tabs:first-child button[aria-pressed=true]{color:var(--series)}
.water .switches .tabs:first-child button[aria-pressed=true]{background:var(--mint)}
.readout{margin:16px 0 20px;align-items:baseline;gap:6px 16px;color:var(--muted);font-size:13px}
.readout strong{font-size:25px;color:var(--series);line-height:1.25;overflow-wrap:anywhere}.readout small{display:inline}
.plot{display:grid;grid-template-columns:auto minmax(0,1fr);gap:10px 12px;padding:4px 0 8px}
.labels,.axis{color:var(--muted);font-size:12px}.labels{display:flex;flex-direction:column;justify-content:space-between;text-align:right;line-height:1;margin-block:-5px}
.scrub{height:188px;cursor:crosshair;touch-action:pan-y;color:var(--series)}.scrub svg{width:100%;height:100%;display:block;overflow:visible;stroke-width:1}
.axis{grid-column:2;flex-wrap:nowrap;gap:2px}.explanation{margin-top:4px}.chartEmpty{min-height:140px;display:grid;justify-items:center;align-content:center;gap:8px;color:var(--muted)}
.floorMap{border-top:1px solid var(--line);padding-top:16px;margin-top:16px}.tiles{margin-top:12px;display:grid;grid-template-columns:repeat(auto-fill,minmax(80px,1fr));gap:8px}
.tiles button{display:grid;text-align:left;justify-content:stretch;gap:4px;font-size:12px;background:var(--wash);padding:9px;color:var(--muted);overflow-wrap:anywhere}
.tiles button strong{font-size:14px;color:var(--series)}.tiles .low{background:var(--blush)}.tiles .low strong{color:var(--red)}
.tiles button.unread{background:var(--field)}.tiles button[aria-pressed=true],.tiles button:hover{box-shadow:inset 0 0 0 2px var(--series)}
@media(max-width:760px){
 .chartHead,.scope,.period{gap:8px}.scope svg{display:none}.scope select,.scope select:last-of-type{flex:1 1 42%;max-width:100%}.scope button{width:100%}
 .period input{width:134px;max-width:100%;padding:6px}.period{justify-content:space-between;width:100%}
 .tabs button{padding-inline:8px}.plot{gap:10px 6px}.axis,.labels{font-size:10px}.axis span:nth-child(even){display:none}
 .scrub{height:156px}.readout{margin:12px 0 16px}.readout strong{font-size:21px}.readout small{width:100%;font-size:12px}
}
</style>
