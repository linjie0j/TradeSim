<script setup>
import { computed, inject } from 'vue'
import { useAuth } from '../../composables/useAuth'

const { currentUser } = useAuth()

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
            密码修改功能尚未开放。
          </p>
        </div>

        <el-button disabled>修改密码</el-button>
      </div>

      <div class="security-row">
        <div>
          <strong>当前登录会话</strong>
          <p class="muted">
            退出后销毁当前服务端 Session，
            再次访问系统需要重新登录。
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
  </div>
</template>

<style scoped>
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