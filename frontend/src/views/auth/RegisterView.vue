<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'

import AuthLayout from '../../layouts/AuthLayout.vue'
import { register } from '../../api/user'

const router = useRouter()

const loading = ref(false)
const errorMessage = ref('')

const form = reactive({
  username: '',
  password: '',
  confirmPassword: ''
})

// 前端提供即时校验，最终业务校验仍由后端负责
function validate() {
  if (!/^[a-zA-Z0-9_]{4,20}$/.test(form.username.trim())) {
    return '用户名须为4至20位字母、数字或下划线'
  }

  const passwordLength = Array.from(form.password).length

  if (passwordLength < 8 || passwordLength > 64) {
    return '密码须为8至64个字符'
  }

  if (!/[a-zA-Z]/.test(form.password)
      || !/[0-9]/.test(form.password)) {
    return '密码至少包含一个英文字母和一个数字'
  }

  if (new TextEncoder().encode(form.password).length > 72) {
    return '密码的UTF-8编码长度不得超过72字节'
  }

  if (form.password.includes('\0')) {
    return '密码包含非法字符'
  }

  if (form.password !== form.confirmPassword) {
    return '两次输入的密码不一致'
  }

  return ''
}

async function handleRegister() {
  if (loading.value) return

  errorMessage.value = validate()

  if (errorMessage.value) return

  loading.value = true

  try {
    // 确认密码只在前端校验，不传递给后端
    await register({
      username: form.username.trim(),
      password: form.password
    })

    form.password = ''
    form.confirmPassword = ''

    ElMessage.success('注册成功，请登录')
    await router.replace('/login')
  } catch (error) {
    errorMessage.value = error.message || '注册失败'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <AuthLayout>
    <div class="page-label">TRADE SIM / 注册</div>

    <h2>创建账户</h2>

    <p class="subtitle">开启你的模拟证券交易实践</p>

    <el-alert
      v-if="errorMessage"
      :title="errorMessage"
      type="error"
      :closable="false"
      show-icon
      class="notice"
    />

    <el-form
      label-position="top"
      @submit.prevent="handleRegister"
    >
      <el-form-item label="用户名">
        <el-input
          v-model="form.username"
          placeholder="4-20位字母、数字或下划线"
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
          autocomplete="new-password"
          placeholder="至少8位，包含字母和数字"
          size="large"
          :disabled="loading"
        />
      </el-form-item>

      <el-form-item label="确认密码">
        <el-input
          v-model="form.confirmPassword"
          type="password"
          show-password
          autocomplete="new-password"
          placeholder="请再次输入密码"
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
        创建账户
      </el-button>
    </el-form>

    <div class="switch-link">
      已有账户？
      <RouterLink to="/login">返回登录</RouterLink>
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
  margin-bottom: 28px;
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
  margin-top: 24px;
  text-align: center;
  font-size: 14px;
  color: #7b8799;
}
</style>