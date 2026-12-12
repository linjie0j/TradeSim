<script setup>
import { reactive, ref, computed } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'

import AuthLayout from '../../layouts/AuthLayout.vue'
import { login } from '../../api/auth'
import { useAuth } from '../../composables/useAuth'
import { safeDestination } from '../../router/destination'

const router = useRouter()
const route = useRoute()

const {
  clearUser,
  refreshUser,
  sessionIssue
} = useAuth()

const loading = ref(false)
const errorMessage = ref('')

const form = reactive({
  username: '',
  password: ''
})

const notice = computed(() => {
  const messages = {
    required: '请先登录后再访问系统。',
    expired: '登录会话已失效，请重新登录。',
    disabled: '当前用户已停用，请联系管理员。',
    logout: '你已安全退出系统。'
  }

  return messages[route.query.reason] || ''
})

async function handleLogin() {
  if (loading.value) return

  errorMessage.value = ''

  if (!/^[a-zA-Z0-9_]{4,20}$/.test(form.username.trim())) {
    errorMessage.value = '请输入有效的用户名'
    return
  }

  if (!form.password) {
    errorMessage.value = '请输入密码'
    return
  }

  if (new TextEncoder().encode(form.password).length > 72
      || form.password.includes('\0')) {
    errorMessage.value = '密码格式不正确'
    return
  }

  loading.value = true

  try {
    await login({
      username: form.username.trim(),
      password: form.password
    })

    clearUser()
    form.password = ''

    // 登录成功后通过当前用户接口确认 Cookie 身份
    const user = await refreshUser()

    if (!user) {
      throw new Error(
        sessionIssue.value === 'disabled'
          ? '当前用户已停用'
          : '无法建立有效登录会话，请重新登录'
      )
    }

    ElMessage.success('登录成功')

    await router.replace({
      name: safeDestination(route.query.next)
    })
  } catch (error) {
    errorMessage.value = error.message || '登录失败'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <AuthLayout>
    <div class="page-label">TRADE SIM / 登录</div>
    <h2>欢迎回来</h2>
    <p class="subtitle">登录你的 TradeSim 用户账户</p>

    <el-alert
      v-if="errorMessage"
      :title="errorMessage"
      type="error"
      :closable="false"
      show-icon
      class="notice"
    />

    <el-alert
      v-else-if="notice"
      :title="notice"
      :type="route.query.reason === 'logout' ? 'success' : 'warning'"
      :closable="false"
      show-icon
      class="notice"
    />

    <el-form
      label-position="top"
      @submit.prevent="handleLogin"
    >
      <el-form-item label="用户名">
        <el-input
          v-model="form.username"
          placeholder="请输入用户名"
          autocomplete="username"
          size="large"
          :disabled="loading"
        />
      </el-form-item>

      <el-form-item label="密码">
        <el-input
          v-model="form.password"
          type="password"
          show-password
          placeholder="请输入密码"
          autocomplete="current-password"
          size="large"
          :disabled="loading"
        />
      </el-form-item>

      <el-button
        type="primary"
        native-type="submit"
        size="large"
        :loading="loading"
        class="submit-button"
      >
        登录系统
      </el-button>
    </el-form>

    <div class="switch-link">
      还没有账户？
      <RouterLink v-if="!loading" to="/register">
        立即注册
      </RouterLink>
    </div>
  </AuthLayout>
</template>

<style scoped>
.page-label {
  font-size: 12px;
  font-weight: 600;
  color: #2457d6;
  letter-spacing: 2px;
}

h2 {
  font-size: 32px;
  margin: 15px 0 10px;
}

.subtitle {
  color: #7b8799;
  margin-bottom: 32px;
}

.notice {
  margin-bottom: 20px;
}

.submit-button {
  width: 100%;
  height: 44px;
  margin-top: 12px;
}

.switch-link {
  margin-top: 26px;
  text-align: center;
  font-size: 14px;
  color: #7b8799;
}
</style>