import {createApp} from 'vue'
import Console from './Console.vue'
import './theme.css'
import {initTheme} from './theme'
initTheme()
createApp(Console).mount('#app')
