import { createApp } from 'vue'
import {
  ElAlert, ElButton, ElCard, ElDatePicker,
  ElDialog, ElDrawer, ElEmpty, ElForm,
  ElFormItem, ElInput, ElOption, ElPagination,
  ElRadioButton, ElRadioGroup, ElSelect, ElTable,
  ElTableColumn, ElTag,
  ElLoading
} from 'element-plus'
import 'element-plus/dist/index.css'

import App from './App.vue'
import router from './router'
import './assets/styles/global.css'

const app = createApp(App)
app.use(router)
for (const component of [
  ElAlert, ElButton, ElCard, ElDatePicker,
  ElDialog, ElDrawer, ElEmpty, ElForm,
  ElFormItem, ElInput, ElOption, ElPagination,
  ElRadioButton, ElRadioGroup, ElSelect, ElTable,
  ElTableColumn, ElTag
]) app.component(component.name, component)
app.use(ElLoading)
app.mount('#app')
