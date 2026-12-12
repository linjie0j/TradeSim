<script setup>
import { computed, inject, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuth } from '../../composables/useAuth'
import { changePassword } from '../../api/user'
import { validateChange } from '../../utils/password'

const router = useRouter()
const { currentUser, clearUser } = useAuth()
const editing = ref(false)
const saving = ref(false)
const error = ref('')
const form = reactive({ currentPassword: '', newPassword: '', confirmation: '' })
const validation = computed(() => validateChange(form))

function resetForm() {
  form.currentPassword = form.newPassword = form.confirmation = ''
  error.value = ''
}

async function submitPassword() {
  if (saving.value || validation.value) return
  saving.value = true
  error.value = ''
  try {
    await changePassword(form)
    resetForm()
    editing.value = false
    clearUser()
    ElMessage.success('密码修改成功，请重新登录')
    await router.replace('/login')
  } catch (failure) {
    error.value = failure.businessResponse
      ? failure.message
      : '暂时无法确认修改结果，请重新登录核实。'
  } finally {
    saving.value = false
  }
}

const requestLogout = inject('requestLogout')

const fields = computed(() => {
  const user = currentUser.value

  if (!user) return []

  return [
    {
      label: '平台用户 ID',
      value: user.id
    },
    {
      label: '用户名',
      value: user.username
    },
    {
      label: '用户角色',
      value: user.role === 'ADMIN'
        ? '系统管理员（ADMIN）'
        : '普通投资者（USER）'
    },
    {
      label: '注册时间',
      // 保留后端返回的时区偏移，不自行猜测时区
      value: user.createTime?.replace('T', ' ') || '—'
    }
  ]
})
</script>

<template>
  <div v-if="currentUser" class="profile">
    <header class="page-heading">
      <div>
        <div class="eyebrow">MY PROFILE</div>
        <h1>个人中心</h1>
        <p>管理和查看当前平台用户的基本信息</p>
      </div>

      <RouterLink to="/home">
        <el-button>返回首页</el-button>
      </RouterLink>
    </header>

    <section class="surface profile-card">
      <div class="identity">
        <div class="large-avatar">
          {{ currentUser.username.charAt(0).toUpperCase() }}
        </div>

        <div>
          <h2>{{ currentUser.username }}</h2>
          <p class="muted">平台用户 · 非证券账户</p>
        </div>

        <el-tag type="success" effect="plain">
          {{ currentUser.status === 'ACTIVE'
             ? '账户正常'
             : currentUser.status }}
        </el-tag>
      </div>

      <div class="section-title">基本资料</div>

      <div
        v-for="field in fields"
        :key="field.label"
        class="detail-row"
      >
        <span class="detail-label">{{ field.label }}</span>
        <span class="detail-value">{{ field.value }}</span>
      </div>

      <div class="detail-row">
        <span class="detail-label">用户状态</span>
        <span class="detail-value">
          {{ currentUser.status === 'ACTIVE'
             ? '正常（ACTIVE）'
             : currentUser.status }}
        </span>
      </div>

      <p class="muted profile-note">
        当前版本的用户资料为只读信息。
      </p>
    </section>

    <section class="surface security-card">
      <h2>账户安全</h2>

      <div class="security-row">
        <div>
          <strong>登录密码</strong>
          <p class="muted">
            修改后，所有设备都需要重新登录。
          </p>
        </div>

        <el-button type="primary" plain @click="editing = true">修改密码</el-button>
      </div>

      <div class="security-row">
        <div>
          <strong>当前登录会话</strong>
          <p class="muted">
            退出后撤销当前 JWT 并清除登录 Cookie，其他设备仍可使用。
          </p>
        </div>

        <el-button
          type="danger"
          plain
          @click="requestLogout"
        >
          退出登录
        </el-button>
      </div>
    </section>

    <el-dialog v-model="editing" title="修改登录密码" width="min(440px, 92vw)"
      :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving"
      destroy-on-close @closed="resetForm">
      <el-form label-position="top" :disabled="saving" @submit.prevent="submitPassword" @input="error = ''">
        <el-form-item label="当前密码">
          <el-input v-model="form.currentPassword" type="password" show-password autocomplete="current-password" />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input v-model="form.newPassword" type="password" show-password autocomplete="new-password" />
        </el-form-item>
        <p class="muted rules">8 至 64 个字符，含英文字母和数字，UTF-8 编码不超过 72 字节。</p>
        <el-form-item label="确认新密码">
          <el-input v-model="form.confirmation" type="password" show-password autocomplete="new-password" />
        </el-form-item>
        <p v-if="error || ((form.newPassword || form.confirmation) && validation)" role="alert" class="warning">
          {{ error || validation }}
        </p>
        <div class="actions">
          <el-button @click="editing = false">取消</el-button>
          <el-button type="primary" native-type="submit" :loading="saving" :disabled="!!validation">
            确认修改
          </el-button>
        </div>
      </el-form>
    </el-dialog>
  </div>
</template>

<style scoped>
.rules { margin: -8px 0 18px; font-size: 12px; line-height: 1.6; }
.warning { color: #b62e3a; font-size: 13px; }
.actions { display: flex; justify-content: flex-end; margin-top: 22px; }

.profile {
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.profile-card,
.security-card {
  padding: 28px;
}

.identity {
  display: flex;
  align-items: center;
  gap: 18px;
  padding-bottom: 26px;
  border-bottom: 1px solid #e8edf4;
}

.identity .el-tag {
  margin-left: auto;
}

.large-avatar {
  display: grid;
  place-items: center;
  width: 70px;
  height: 70px;
  border-radius: 18px;
  background: #e9efff;
  color: #2457d6;
  font-weight: 600;
  font-size: 30px;
  flex-shrink: 0;
}

.identity h2 {
  font-size: 23px;
}

.identity p {
  margin: 8px 0 0;
}

.section-title {
  font-size: 15px;
  font-weight: 600;
  margin: 26px 0 8px;
}

.detail-row {
  display: grid;
  grid-template-columns: 180px minmax(0, 1fr);
  gap: 20px;
  padding: 19px 0;
  border-bottom: 1px solid #edf0f5;
  font-size: 14px;
}

.detail-label {
  color: #7b899c;
}

.detail-value {
  color: #34445c;
  font-weight: 500;
  overflow-wrap: anywhere;
}

.profile-note {
  margin: 24px 0 0;
  font-size: 12px;
}

.security-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 22px 0;
  gap: 20px;
}

.security-row + .security-row {
  border-top: 1px solid #edf0f5;
}

.security-row p {
  margin: 8px 0 0;
  font-size: 13px;
}

@media (max-width: 600px) {
  .detail-row {
    grid-template-columns: 100px minmax(0, 1fr);
  }

  .profile-card,
  .security-card {
    padding: 20px;
  }
}
</style>
