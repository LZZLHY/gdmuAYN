import {ref} from 'vue'

export type Theme='light'|'dark'|'system'
const storage='gdmu.console.appearance'
const system=window.matchMedia('(prefers-color-scheme: dark)')
export const currentTheme=ref<Theme>('system')
function read(){
  let v:string|null=null
  try{v=localStorage.getItem(storage)}catch{}
  currentTheme.value=v==='light'||v==='dark'?v:'system'
  apply()
}
function apply(){
  const dark=currentTheme.value==='system'?system.matches:currentTheme.value==='dark'
  document.documentElement.dataset.theme=dark?'dark':'light'
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content',dark?'#10151f':'#f6f8fb')
}
export function chooseTheme(t:Theme){
  currentTheme.value=t
  try{ localStorage.setItem(storage,t) }catch{}
  apply()
}
export function initTheme(){
  read()
  system.addEventListener('change',apply)
  window.addEventListener('storage',e=>{if(e.key===storage)read()})
}
