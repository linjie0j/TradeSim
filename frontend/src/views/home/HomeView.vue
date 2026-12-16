<script setup>
import { useAuth } from '../../composables/useAuth'
import { useFund } from '../../composables/useFund'
import { formatMoney } from '../../utils/money'

const { currentUser } = useAuth()
const { state, account, balances, queryError, load } = useFund({ includeFlows: false, trackPending: false })

const actions = {
  notOpened: { text: '申请开户', route: 'account' },
  uninitialized: { text: '初始化模拟资金', route: 'funds' },
  active: { text: '管理模拟资金', route: 'funds' },
  closed: { text: '查看历史资金', route: 'funds' },
  closedUninitialized: { text: '查看历史资金', route: 'funds' }
}
</script>

<template>
  <div class="dashboard">
    <header class="page-heading">
      <div>
        <div class="eyebrow">OVERVIEW</div>
        <h1>首页概览</h1>

        <p>
          欢迎使用 TradeSim，{{ currentUser?.username }}
        </p>
      </div>

      <el-tag type="info" effect="plain">
        模拟交易环境
      </el-tag>
    </header>

    <div class="overview-grid">
      <section class="surface overview-card">
        <div class="metric-label">当前用户</div>
        <div class="metric-value">
          {{ currentUser?.username || '—' }}
        </div>
        <div class="metric-note">TradeSim 平台用户</div>
      </section>

      <section class="surface overview-card">
        <div class="metric-label">用户角色</div>

        <div class="metric-value">
          {{ currentUser?.role === 'ADMIN'
             ? '系统管理员'
             : '普通投资者' }}
        </div>

        <div class="metric-note">
          {{ currentUser?.role }}
        </div>
      </section>

      <section class="surface overview-card">
        <div class="metric-label">用户状态</div>

        <div class="metric-value status-active">
          {{ currentUser?.status === 'ACTIVE'
             ? '正常'
             : '—' }}
        </div>

        <div class="metric-note">由后端实时验证</div>
      </section>
    </div>

    <section class="surface account-panel">
      <h2>模拟证券账户与资金</h2>
      <p>
        <RouterLink to="/trade">模拟交易</RouterLink>
        <RouterLink class="account-link" to="/orders">查询委托</RouterLink>
        <span v-if="balances" class="muted"> · 冻结 {{ formatMoney(balances.frozenBalance) }} 元</span>
      </p>
      <p v-if="state === 'loading'" class="muted" role="status">正在查询账户与资金…</p>
      <template v-else-if="state === 'error'">
        <p class="muted" role="alert">查询账户或资金失败。{{ queryError }}</p>
        <el-button type="primary" @click="load()">重新查询</el-button>
        <RouterLink class="account-link" :to="{ name: 'account' }">证券账户</RouterLink>
      </template>
      <template v-else>
        <p v-if="state === 'notOpened'" class="muted">尚未开立模拟证券账户。</p>
        <p v-else-if="state === 'uninitialized'" class="muted">资金账户尚未初始化。</p>
        <p v-else-if="state === 'closedUninitialized'" class="muted">账户已销户且从未初始化资金。</p>
        <p v-else-if="balances" class="muted">
          {{ state === 'closed' ? '历史可用资金' : '可用资金' }} {{ formatMoney(balances.availableBalance) }} 元
        </p>
        <RouterLink v-slot="{ href, navigate }" :to="{ name: actions[state].route }" custom>
          <el-button tag="a" :href="href" type="primary" @click="navigate">{{ actions[state].text }}</el-button>
        </RouterLink>
        <RouterLink v-if="account" class="account-link" :to="{ name: 'account' }">证券账户</RouterLink>
      </template>
    </section>

    <section class="surface quick-panel">
      <div>
        <h2>个人中心</h2>
        <p class="muted">
          查看用户基本资料、账户状态及安全信息。
        </p>
      </div>

      <RouterLink to="/profile">
        <el-button>查看资料</el-button>
      </RouterLink>
    </section>

    <div class="system-notice">
      <strong>使用说明</strong>
      <p>
        本平台仅用于模拟证券交易与软件工程学习，
        不接入真实证券交易系统，不涉及真实资金。
      </p>
    </div>
  </div>
</template>

<style scoped>
.dashboard {
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.overview-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
}

.overview-card {
  padding: 24px;
  border-top: 3px solid #dce6f8;
}

.metric-label {
  color: #748297;
  font-size: 13px;
  margin-bottom: 17px;
}

.metric-value {
  color: #1d2c44;
  font-size: 25px;
  font-weight: 600;
  overflow-wrap: anywhere;
}

.metric-note {
  color: #8a97a9;
  font-size: 12px;
  margin-top: 13px;
}

.status-active {
  color: #16805a;
}

.account-panel {
  padding: 24px;
}

.account-link {
  margin-inline-start: 14px;
}

.account-panel p {
  margin: 14px 0 18px;
  line-height: 1.7;
}

.quick-panel {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 24px;
  gap: 16px;
}

.quick-panel p {
  margin: 10px 0 0;
}

.system-notice {
  border-left: 3px solid #b6c8ea;
  padding: 5px 16px;
  color: #76849a;
  font-size: 12px;
  line-height: 1.8;
}

.system-notice p {
  margin: 5px 0 0;
}

@media (max-width: 1000px) {
  .overview-grid {
    gap: 12px;
  }

  .overview-card {
    padding: 16px;
  }

  .metric-value {
    font-size: 20px;
  }
}

@media (max-width: 600px) {
  .overview-grid {
    grid-template-columns: 1fr;
  }
}
</style>
