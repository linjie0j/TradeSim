<script setup>
import { computed, ref, watch } from 'vue'
import { closeAccount, openAccount, updateAccountName } from '../../api/account'
import { useAuth } from '../../composables/useAuth'
import { readOrder } from '../../utils/pendingOrderOperation'
import { useAccount } from '../../composables/useAccount'
import { useFund } from '../../composables/useFund'

const { state, account, queryError, notice, submitting, reload, submit } = useAccount()
const {
  state: fundState, account: fundAccount, balances, pending, queryError: fundError,
  load: loadFunds, closeWithFundCheck
} = useFund({ includeFlows: false })

const { currentUser } = useAuth()
const closeHint = computed(() => {
  if (fundState.value === 'loading') return '正在核对销户所需的资金状态…'
  if (fundState.value === 'error') return '无法核对资金状态。' + fundError.value
  if (fundAccount.value?.id !== account.value?.id || !['active', 'uninitialized'].includes(fundState.value)) {
    return '证券账户和资金状态暂不一致，请重新查询。'
  }
  try {
    if (readOrder(currentUser.value?.id, account.value?.id)) return '请先前往模拟交易核对待确认委托。'
  } catch (e) { return e.message }
  if (balances.value && balances.value.frozenBalance !== '0.00') return '存在待处理委托或冻结资金，无法销户。请先撤销委托或等待到期解冻。'
  if (pending.value.error) return pending.value.error
  if (pending.value.busy || pending.value.operation) return '请先前往资金管理确认待处理的资金请求。'
  if (balances.value && (balances.value.availableBalance !== '0.00' || balances.value.frozenBalance !== '0.00')) {
    return '账户存在可用或冻结资金，请前往资金管理处理后再申请销户。'
  }
  return ''
})

const openName = ref('')
const newName = ref('')
const dialog = ref('')

watch(() => account.value?.id, () => {
  dialog.value = ''
  newName.value = ''
  if (account.value) openName.value = ''
}, { flush: 'sync' })

function refreshAccountAndFunds() {
  return Promise.all([reload(), loadFunds()])
}

function showDialog(action) {
  if (action === 'close' && closeHint.value) return
  notice.value = null
  newName.value = account.value.accountName
  dialog.value = action
}

function dismissDialog() {
  if (!dialog.value || submitting.value) return

  dialog.value = ''
  notice.value = null
}

async function createAccount() {
  if (await submit('notOpened', () => openAccount(openName.value), '已提交开户。')) await loadFunds()
}

async function confirmDialog(action) {
  if (!action || dialog.value !== action || submitting.value) return

  const rename = action === 'rename'
  if (!rename && closeHint.value) {
    notice.value = { type: 'warning', text: closeHint.value }
    return
  }
  const accountId = account.value.id
  const operation = rename
    ? () => updateAccountName(newName.value)
    : () => closeWithFundCheck(accountId, closeAccount)
  const message = rename ? '账户名称已更新。' : '证券账户已销户。'

  if (await submit('active', operation, message)) dialog.value = ''
  if (!rename) await loadFunds()
}

function formatTime(value) {
  return value?.replace('T', ' ') ?? '—'
}
</script>

<template>
  <div class="account-page">
    <header class="page-heading">
      <div>
        <h1>模拟证券账户</h1><RouterLink style="font-size:13px" to="/portfolio">资产总览 →</RouterLink>
        <p>查看账户信息及办理开户、改名和销户。</p>
      </div>
    </header>

    <el-alert
      v-if="notice && (!dialog || state !== 'active')"
      :type="notice.type"
      :title="notice.text"
      :closable="false"
      show-icon
    />

    <section v-if="state === 'loading'" class="surface account-card" aria-busy="true">
      <p role="status">正在查询证券账户…</p>
    </section>

    <section v-else-if="state === 'error'" class="surface account-card">
      <h2>暂时无法查询证券账户</h2>
      <p class="muted" role="alert">{{ queryError }}</p>
      <el-button type="primary" :disabled="submitting" @click="refreshAccountAndFunds">重新查询</el-button>
    </section>

    <section v-else-if="state === 'notOpened'" class="surface account-card">
      <h2>申请开户</h2>
      <p class="muted">每位用户只能开立一次模拟证券账户。销户后无法重新开户。</p>

      <el-form class="name-form" label-position="top" @submit.prevent="createAccount">
        <el-form-item label="账户名称">
          <el-input v-model="openName" :disabled="submitting" placeholder="请输入账户名称" />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="submitting">申请开户</el-button>
      </el-form>
    </section>

    <section v-else-if="account" class="surface account-card">
      <h2>{{ state === 'active' ? '账户详情' : '历史账户' }}</h2>

      <dl class="account-details">
        <dt>账户 ID</dt>
        <dd>{{ account.id }}</dd>
        <dt>账户名称</dt>
        <dd class="account-name">{{ account.accountName }}</dd>
        <dt>账户状态</dt>
        <dd>
          <el-tag :type="state === 'active' ? 'success' : 'info'" effect="plain">
            {{ state === 'active' ? '正常（ACTIVE）' : '已销户（CLOSED）' }}
          </el-tag>
        </dd>
        <dt>开户时间</dt>
        <dd>{{ formatTime(account.createTime) }}</dd>
        <dt>更新时间</dt>
        <dd>{{ formatTime(account.updateTime) }}</dd>
        <dt>销户时间</dt>
        <dd>{{ formatTime(account.closeTime) }}</dd>
      </dl>

      <div v-if="state === 'active'" class="account-actions">
        <el-button :disabled="submitting" @click="showDialog('rename')">修改账户名称</el-button>
        <el-button type="danger" plain :disabled="submitting || Boolean(closeHint)" @click="showDialog('close')">申请销户</el-button>
      </div>
      <p v-if="state === 'active' && closeHint" class="muted" role="status">{{ closeHint }}</p>
      <p v-if="state === 'closed'" class="muted">已销户记录仅供查询。</p>
      <div class="account-actions">
        <RouterLink :to="{ name: 'funds' }">{{ state === 'closed' ? '查看历史资金' : '前往资金管理' }}</RouterLink>
        <el-button v-if="state === 'active' && closeHint" text :disabled="submitting || fundState === 'loading'"
                   @click="refreshAccountAndFunds">重新核对账户与资金</el-button>
      </div>
    </section>

    <el-dialog
      :model-value="Boolean(dialog) && state === 'active'"
      :title="dialog === 'rename' ? '修改账户名称' : '确认销户'"
      width="min(460px, calc(100vw - 36px))"
      :close-on-click-modal="!submitting"
      :close-on-press-escape="!submitting"
      :show-close="!submitting"
      @update:model-value="dismissDialog"
    >
      <el-alert
        v-if="notice"
        class="dialog-notice"
        :type="notice.type"
        :title="notice.text"
        :closable="false"
        show-icon
      />

      <el-form v-if="dialog === 'rename'" label-position="top" @submit.prevent="confirmDialog('rename')">
        <el-form-item label="新账户名称">
          <el-input v-model="newName" :disabled="submitting" />
        </el-form-item>
      </el-form>
      <template v-else>
        <p>销户不可逆，销户后无法重新开户。历史账户与资金流水仍可查询。</p>
        <RouterLink :to="{ name: 'funds' }">前往资金管理</RouterLink>
      </template>

      <template #footer>
        <el-button :disabled="submitting" @click="dismissDialog">取消</el-button>
        <el-button
          :type="dialog === 'rename' ? 'primary' : 'danger'"
          :loading="submitting"
          @click="confirmDialog(dialog)"
        >
          {{ dialog === 'rename' ? '保存名称' : '确认销户' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.account-page {
  display: grid;
  gap: 22px;
}

.account-card {
  padding: clamp(18px, 4vw, 30px);
}

.account-card p {
  line-height: 1.7;
  margin: 10px 0 18px;
}

.name-form {
  max-width: 420px;
  margin-top: 22px;
}

.account-details {
  display: grid;
  grid-template-columns: minmax(86px, 150px) minmax(0, 1fr);
  gap: 16px 20px;
  margin: 24px 0;
  color: #34445c;
}

.account-details dt {
  color: #687891;
}

.account-details dd {
  margin: 0;
  overflow-wrap: anywhere;
}

.account-name {
  white-space: pre-wrap;
}

.account-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  border-top: 1px solid #e8edf4;
  padding-top: 20px;
}

.account-actions .el-button {
  margin: 0;
}

.dialog-notice {
  margin-bottom: 16px;
}
</style>
