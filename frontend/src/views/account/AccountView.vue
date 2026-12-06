<script setup>
import { ref } from 'vue'
import { closeAccount, openAccount, updateAccountName } from '../../api/account'
import { useAccount } from '../../composables/useAccount'

const { state, account, queryError, notice, submitting, reload, submit } = useAccount()

const openName = ref('')
const newName = ref('')
const dialog = ref('')

function showDialog(action) {
  notice.value = null
  newName.value = account.value.accountName
  dialog.value = action
}

function dismissDialog() {
  if (!dialog.value || submitting.value) return

  dialog.value = ''
  notice.value = null
}

function createAccount() {
  return submit('notOpened', () => openAccount(openName.value), '已提交开户。')
}

async function confirmDialog(action) {
  if (dialog.value !== action) return

  const rename = action === 'rename'
  const operation = rename ? () => updateAccountName(newName.value) : closeAccount
  const message = rename ? '账户名称已更新。' : '证券账户已销户。'

  if (await submit('active', operation, message)) dialog.value = ''
}

function formatTime(value) {
  return value?.replace('T', ' ') ?? '—'
}
</script>

<template>
  <div class="account-page">
    <header class="page-heading">
      <div>
        <h1>模拟证券账户</h1>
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
      <el-button type="primary" :disabled="submitting" @click="reload">重新查询</el-button>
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
        <el-button type="danger" plain :disabled="submitting" @click="showDialog('close')">申请销户</el-button>
      </div>
      <p v-else class="muted">已销户记录仅供查询。</p>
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
      <p v-else>销户后账户记录仍可查询，无法重新开户。确认申请销户吗？</p>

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
