<script setup lang="ts">
import {Sun,MoonStar,Monitor} from 'lucide-vue-next'
import {currentTheme,chooseTheme} from './theme'
const choices=[{id:'light',name:'浅色',icon:Sun},{id:'dark',name:'深色',icon:MoonStar},{id:'system',name:'跟随系统',icon:Monitor}] as const
</script>
<template>
 <div class="appearance" role="group" aria-label="外观主题">
  <button v-for="t in choices" :key="t.id" :aria-label="t.name" :title="t.name" :aria-pressed="currentTheme===t.id" @click="chooseTheme(t.id)"><component :is="t.icon"/></button>
 </div>
</template>
