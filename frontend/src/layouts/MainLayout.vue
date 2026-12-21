<script setup>
import {
  ref,
  computed,
  provide,
  watch,
  onMounted,
  onUnmounted
} from 'vue'

import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'

import { logout } from '../api/auth'
import { useAuth } from '../composables/useAuth'
import { safeDestination } from '../router/destination'

const router = useRouter()
const route = useRoute()

const {
  currentUser,
  sessionIssue,
  identityVersion,
  refreshUser,
  clearUser
} = useAuth()

const folded = ref(false)
const logoutVisible = ref(false)
const loggingOut = ref(false)
const logoutError = ref('')

const checking = ref(false)
const verifyError = ref('')

const username = computed(
  () => currentUser.value?.username || ''
)

const initial = computed(
  () => username.value.charAt(0).toUpperCase()
)

const businessMenus = [
  { name: '证券持仓', mark: '持仓', to: '/positions' },
  { name: '成交记录', mark: '成', to: '/trades' }
]

function openLogout() {
  if (checking.value || loggingOut.value) return

  logoutError.value = ''
  logoutVisible.value = true
}

// 允许个人中心复用同一个退出确认弹窗
provide('requestLogout', openLogout)

async function confirmLogout() {
  if (loggingOut.value) return

  loggingOut.value = true
  logoutError.value = ''

  try {
    // 等待后端确认撤销 JWT
    await logout()

    clearUser()
    logoutVisible.value = false

    ElMessage.success('已退出登录')

    await router.replace({
      name: 'login',
      query: { reason: 'logout' }
    })
  } catch (error) {
    // 请求失败时不能假装退出成功
    logoutError.value =
      `${error.message}，暂时无法确认退出结果，请重试。`
  } finally {
    loggingOut.value = false
  }
}

// API 与标签页验证共用身份失效后的跳转。
watch(currentUser, (user, previousUser) => {
  const reason = sessionIssue.value
  if (user || !previousUser || !reason || !route.meta.requiresAuth) return

  router.replace({
    name: 'login',
    query: { reason, next: safeDestination(route.name) }
  })
})

// 用户重新进入浏览器标签页时验证身份
async function verifyIdentity() {
  if (checking.value
      || loggingOut.value
      || logoutVisible.value) return

  checking.value = true

  try {
    await refreshUser()
    verifyError.value = ''
  } catch (error) {
    // 验证异常时暂时隐藏受保护内容
    // 不把网络异常误判为用户退出
    verifyError.value = error.message
  } finally {
    checking.value = false
  }
}

function onVisibilityChange() {
  if (document.visibilityState === 'visible') {
    verifyIdentity()
  }
}

onMounted(() => {
  document.addEventListener(
    'visibilitychange',
    onVisibilityChange
  )
})

onUnmounted(() => {
  document.removeEventListener(
    'visibilitychange',
    onVisibilityChange
  )
})
</script>

<template>
  <div class="workspace" :class="{ folded }">
    <aside class="sidebar">
      <div class="brand">
        <img class="logo" src="/logo.webp" alt="" />

        <div class="brand-text">
          <strong>TradeSim</strong>
          <small>SECURITIES SIMULATION</small>
        </div>
      </div>

      <nav class="navigation">
        <div class="nav-heading">工作台</div>

        <RouterLink class="nav-item" to="/home">
          <span class="nav-mark">首</span>
          <span>首页概览</span>
        </RouterLink>
        <RouterLink class="nav-item" to="/portfolio">
          <span class="nav-mark">览</span><span>资产总览</span>
        </RouterLink>


        <div class="nav-heading">证券业务</div>

        <RouterLink class="nav-item" :to="{ name: 'account' }">
          <span class="nav-mark">账</span>
          <span>模拟证券账户</span>
        </RouterLink>

        <RouterLink class="nav-item" :to="{ name: 'funds' }">
          <span class="nav-mark">资</span>
          <span>资金管理</span>
        </RouterLink>

        <RouterLink class="nav-item" :class="{ 'router-link-active': route.name === 'market-detail' }" :to="{ name: 'market' }">
          <span class="nav-mark">行</span>
          <span>证券行情</span>
        </RouterLink>

        <RouterLink class="nav-item" to="/watchlist">
          <span class="nav-mark">自</span>
          <span>自选证券</span>
        </RouterLink>

        <RouterLink class="nav-item" to="/trade">
          <span class="nav-mark">交</span><span>模拟交易</span>
        </RouterLink>
        <RouterLink class="nav-item" to="/orders">
          <span class="nav-mark">委</span><span>交易委托</span>
        </RouterLink>

        <RouterLink
          v-for="item in businessMenus"
          :key="item.name"
          class="nav-item"
          :to="item.to"
        >
          <span class="nav-mark">{{ item.mark.charAt(0) }}</span>
          <span>{{ item.name }}</span>
        </RouterLink>

        <div class="nav-heading">用户管理</div>

        <RouterLink class="nav-item" to="/profile">
          <span class="nav-mark">人</span>
          <span>个人中心</span>
        </RouterLink>
      </nav>

      <div class="sidebar-footer">
        <div class="version-label">TradeSim v0.10.0</div>
        <div>证券模拟交易平台</div>
      </div>
    </aside>

    <section class="workspace-main">
      <header class="topbar">
        <button class="nav-toggle" :aria-label="folded?'展开菜单':'收起菜单'" @click="folded=!folded">☰</button>
        <div class="breadcrumb">
          TradeSim
          <span>/</span>
          <strong>{{ route.meta.title }}</strong>
        </div>

        <div class="header-actions">
          <RouterLink class="user-link" to="/profile">
            <div class="avatar">{{ initial }}</div>
            <span>{{ username }}</span>
          </RouterLink>

          <span class="header-divider"></span>

          <el-button
            text
            :disabled="checking || loggingOut"
            @click="openLogout"
          >
            退出登录
          </el-button>
        </div>
      </header>

      <main class="main-content">
        <p class="simulation-notice">模拟限价交易 · 下一交易日收盘后按同步日线撮合 · 不涉及真实资金</p>
        <section v-if="verifyError" class="surface verify-panel">
          <h2>暂时无法验证身份</h2>

          <p class="muted">{{ verifyError }}</p>

          <el-button
            type="primary"
            :loading="checking"
            @click="verifyIdentity"
          >
            重新验证
          </el-button>
        </section>

        <RouterView v-else-if="currentUser" :key="identityVersion + ':' + currentUser.id" />
      </main>

      <footer class="workspace-footer">
        TradeSim · 仅用于证券模拟交易及软件工程学习
      </footer>
    </section>

    <el-dialog
      v-model="logoutVisible"
      title="确认退出登录"
      width="420px"
      :close-on-click-modal="!loggingOut"
      :close-on-press-escape="!loggingOut"
      :show-close="!loggingOut"
    >
      <p class="logout-description">
        退出后需要重新登录才能访问系统。
        当前 JWT 将被撤销，其他设备不受影响。
      </p>

      <el-alert
        v-if="logoutError"
        :title="logoutError"
        type="error"
        :closable="false"
        show-icon
      />

      <template #footer>
        <el-button
          :disabled="loggingOut"
          @click="logoutVisible = false"
        >
          取消
        </el-button>

        <el-button
          type="danger"
          :loading="loggingOut"
          @click="confirmLogout"
        >
          确认退出
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.simulation-notice { margin: 0 0 16px; font-size: 13px; line-height: 1.6; color: #536882; }
.workspace {
  min-height: 100vh;
  display: grid;
  grid-template-columns: 232px minmax(0, 1fr);
  background: #f3f6fa;
}

.sidebar {
  position: sticky;
  top: 0;
  height: 100vh;
  display: flex;
  flex-direction: column;
  padding: 24px 14px;
  background: #12213b;
  color: #d8e2f2;
}

.brand {
  display: flex;
  gap: 11px;
  align-items: center;
  padding: 4px 10px 26px;
}

.logo {
  flex-shrink: 0;
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border-radius: 10px;
  background: #3973ed;
  color: white;
  font-size: 23px;
  font-weight: 700;
}

.brand-text {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.brand-text strong {
  color: white;
  font-size: 21px;
}

.brand-text small {
  color: #90a5c4;
  font-size: 8px;
  letter-spacing: .9px;
}

.navigation {
  flex: 1;
  overflow-y: auto;
}

.nav-heading {
  color: #8094b1;
  font-size: 11px;
  letter-spacing: 1px;
  margin: 24px 12px 10px;
}

.nav-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 11px;
  min-height: 42px;
  padding: 9px 12px;
  margin-bottom: 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #c4d1e5;
  text-align: left;
  font-size: 13px;
  text-decoration: none;
}

.nav-item:not(.disabled):hover {
  background: #203553;
  text-decoration: none;
}

.nav-item.router-link-active {
  background: #2856a9;
  color: white;
  font-weight: 600;
}

.nav-mark {
  display: grid;
  place-items: center;
  width: 21px;
  height: 21px;
  border: 1px solid currentColor;
  border-radius: 5px;
  font-size: 10px;
  opacity: .9;
  flex-shrink: 0;
}

.disabled {
  color: #8191aa;
  cursor: not-allowed;
}

.locked {
  margin-left: auto;
  font-size: 10px;
  color: #8294b0;
  white-space: nowrap;
}

.sidebar-footer {
  border-top: 1px solid #2c3c55;
  padding: 18px 10px 0;
  color: #8094b1;
  font-size: 11px;
  line-height: 1.8;
}

.version-label {
  font-weight: 600;
  color: #b7c9e4;
}

.workspace-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 68px;
  padding: 0 30px;
  gap: 14px;
  background: white;
  border-bottom: 1px solid #e4e9f1;
}

.breadcrumb {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  color: #8591a3;
}

.breadcrumb strong {
  color: #33435b;
  font-weight: 500;
}

.header-actions,
.user-link {
  display: flex;
  align-items: center;
  gap: 12px;
}

.user-link {
  color: #34445c;
  font-size: 13px;
}

.avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #e9efff;
  color: #2457d6;
  font-weight: 600;
}

.header-divider {
  height: 22px;
  width: 1px;
  background: #e4e9f1;
}

.main-content {
  flex: 1;
  padding: 32px;
  width: 100%;
  max-width: 1440px;
  margin: 0 auto;
}

.workspace-footer {
  padding: 24px;
  text-align: center;
  font-size: 12px;
  color: #8b98aa;
}

.logout-description {
  line-height: 1.8;
  margin-top: 0;
}

.verify-panel {
  padding: 32px;
}

@media (max-width: 900px) {
  .workspace {
    grid-template-columns: 180px minmax(0, 1fr);
  }

  .brand-text small,
  .locked {
    display: none;
  }

  .main-content {
    padding: 20px;
  }

  .topbar {
    padding: 0 20px;
  }
}

@media (max-width: 600px) {
  .workspace {
    grid-template-columns: minmax(0, 1fr);
  }

  .sidebar {
    position: static;
    height: auto;
    padding: 12px;
  }

  .brand {
    padding-bottom: 12px;
  }

  .navigation {
    display: flex;
    gap: 6px;
  }

  .nav-heading,
  .sidebar-footer,
  .nav-item.disabled {
    display: none;
  }

  .nav-item {
    width: auto;
    flex-shrink: 0;
  }

  .main-content {
    padding: 16px;
  }

  .breadcrumb {
    font-size: 12px;
  }

  .header-actions {
    gap: 4px;
  }
}

.nav-toggle{display:none}
@media(min-width:901px){
  .folded{grid-template-columns:minmax(0,1fr)}
  .folded .sidebar{display:none}
  .nav-toggle{display:block;border:0;color:#456080;background:transparent;font-size:18px;cursor:pointer;padding:6px 12px 6px 0}
  .breadcrumb{margin-right:auto}
}
@media(max-width:600px){
  .breadcrumb{display:none}
  .header-actions{width:100%;justify-content:space-between;min-width:0}
  .user-link{min-width:0;overflow:hidden;white-space:nowrap}
  .navigation{overflow-x:auto;min-width:0}
  .sidebar{min-width:0}
  .topbar{min-height:48px;padding:0 14px}
}
</style>
