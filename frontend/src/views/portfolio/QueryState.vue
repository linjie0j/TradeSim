<script setup>
defineProps({source:Object})
defineEmits(['retry'])
</script>
<template>
  <div v-if="source.loading" class="pf-message" role="status">正在加载…</div>
  <div v-else-if="source.error" class="pf-message" role="alert">
    <RouterLink v-if="source.error.code===2002" to="/account">尚未开户，前往证券开户 →</RouterLink>
    <RouterLink v-else-if="source.error.code===2004" to="/funds">资金未初始化，前往资金管理 →</RouterLink>
    <template v-else>{{ source.error.message }} <el-button size="small" @click="$emit('retry')">重试</el-button></template>
  </div>
  <slot v-else-if="source.data" :data="source.data"/>
</template>
<style scoped>.pf-message{padding:28px 10px;color:#697b94;text-align:center;font-size:14px;overflow-wrap:anywhere}</style>
