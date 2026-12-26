<script setup lang="ts">
import {ref,computed} from 'vue'
import type {Day} from './api'
const props=defineProps<{days:Day[]}>()
const selected=ref(-1)
const total=(d:Day)=>d.reads+d.changes+d.alerts
const sum=computed(()=>props.days.reduce((n,d)=>n+total(d),0))
const step=computed(()=>Math.max(1,Math.ceil(Math.max(0,...props.days.map(total))/3)))
const active=computed(()=>props.days[selected.value]||props.days.at(-1))
const label=(v:string)=>v.slice(5).replace('-','/')
const y=(v:number)=>132-v/step.value*40
</script>
<template>
 <section class="panel trend">
  <div class="panelHead"><div><h2>操作趋势</h2><p>近 7 天 · 共 {{sum}} 次</p></div>
   <div class="legend"><span>管理操作</span><span>设备核对</span><span>验证失败</span></div>
  </div>
  <svg class="chart" viewBox="0 0 532 166" role="group" aria-label="近七天管理操作，选择日期查看明细">
   <g v-for="line in [0,1,2,3]" :key="line"><line x1="28" x2="528" :y1="132-line*40" :y2="132-line*40"/><text x="19" text-anchor="end" :y="136-line*40">{{line*step}}</text></g>
   <g v-for="(d,i) in days" :key="d.date" :transform="'translate('+(46+i*71)+',0)'" class="chartDay"
    role="button" tabindex="0" :aria-pressed="active===d" :aria-label="d.date+' 共 '+total(d)+' 次'" @focus="selected=i" @mouseenter="selected=i" @click="selected=i" @keydown.enter="selected=i" @keydown.space.prevent="selected=i">
    <rect class="activeDay" x="-12" y="3" width="62" height="158" rx="7"/>
    <rect class="bar primaryBar" x="3" :y="y(d.changes)" width="32" :height="132-y(d.changes)" rx="3"/>
    <rect class="bar readBar" x="3" :y="y(d.changes+d.reads)" width="32" :height="132-y(d.reads)" rx="3"/>
    <rect class="bar failedBar" x="3" :y="y(total(d))" width="32" :height="132-y(d.alerts)" rx="3"/>
    <text x="19" text-anchor="middle" y="153">{{label(d.date)}}</text>
   </g>
  </svg>
  <div class="dayDetail" v-if="active"><strong>{{label(active.date)}}</strong><span>管理操作 {{active.changes}}</span><span>设备核对 {{active.reads}}</span><span>验证失败 {{active.alerts}}</span></div>
 </section>
</template>
