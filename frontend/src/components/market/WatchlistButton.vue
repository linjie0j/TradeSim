<script setup>
import { computed, ref } from 'vue'
import { addItem, containsItem, removeItem } from '../../api/watchlist'

const props = defineProps({ security: { type: Object, required: true } })
const id = props.security.securityId
const eligible = computed(() => props.security.listingStatus === 'LISTED'
  && props.security.currentStStatus === 'NORMAL')
const selected = ref(null)
const busy = ref(false)
const error = ref('')

async function update() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (selected.value === null) {
      const result = await containsItem(id)
      if (typeof result !== 'boolean') throw new Error('自选状态异常')
      selected.value = result
    } else {
      await (selected.value ? removeItem(id) : addItem(id))
      selected.value = !selected.value
    }
  } catch (failure) {
    selected.value = null
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

update()
</script>

<template>
  <template v-if="error">
    <span role="alert">{{ error }}</span>
    <el-button :loading="busy" @click="update">重查自选状态</el-button>
  </template>
  <template v-else-if="selected">
    <el-tag type="success">已加入自选</el-tag>
    <el-button plain :loading="busy" @click="update">移除自选</el-button>
  </template>
  <el-button v-else type="primary" :loading="busy" :disabled="!eligible || selected === null" @click="update">
    {{ selected === null ? '查询自选中' : eligible ? '加入自选' : '暂不可加入自选' }}
  </el-button>
</template>
