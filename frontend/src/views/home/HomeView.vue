<script setup>
import { useAuth } from '../../composables/useAuth'

const { currentUser } = useAuth()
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
      <div class="panel-heading">
        <h2>模拟证券账户</h2>
        <el-tag type="info" effect="plain">尚未开放</el-tag>
      </div>

      <div class="account-empty">
        <div class="empty-symbol">+</div>

        <h2>证券开户功能尚未开放</h2>

        <p>
          平台用户认证已开放。
          模拟证券开户、初始虚拟资金及资产管理将在后续版本提供。
        </p>

        <el-button type="primary" disabled>
          申请模拟开户
        </el-button>
      </div>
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

.panel-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.account-empty {
  text-align: center;
  padding: 36px 20px 44px;
}

.empty-symbol {
  display: grid;
  place-items: center;
  margin: 0 auto 20px;
  width: 54px;
  height: 54px;
  border-radius: 16px;
  background: #eaf0fc;
  color: #3973ed;
  font-size: 32px;
  font-weight: 400;
}

.account-empty h2 {
  font-size: 20px;
}

.account-empty p {
  color: #8491a3;
  line-height: 1.8;
  font-size: 14px;
  margin: 12px auto 24px;
  max-width: 460px;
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