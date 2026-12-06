<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { safeDestination } from '../router/destination'

const route = useRoute()

const forbidden = computed(
  () => route.query.reason === 'forbidden'
)
</script>

<template>
  <main class="status-page">
    <section class="surface status-card">
      <div class="eyebrow">TRADESIM</div>

      <div class="status-code">
        {{ forbidden ? '403' : 'SERVICE' }}
      </div>

      <h1>
        {{ forbidden
           ? '无访问权限'
           : '暂时无法验证身份' }}
      </h1>

      <p class="muted">
        {{ forbidden
           ? '当前身份不允许访问此资源。'
           : '请检查后端服务或网络连接，然后重新尝试。' }}
      </p>

      <RouterLink
        :to="{ name: safeDestination(route.query.next) }"
      >
        <el-button type="primary">重新尝试</el-button>
      </RouterLink>

      <RouterLink :to="{ name: 'login', query: { next: safeDestination(route.query.next) } }">
        <el-button>返回登录</el-button>
      </RouterLink>
    </section>
  </main>
</template>

<style scoped>
.status-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
}

.status-card {
  padding: 48px 32px;
  max-width: 480px;
  width: 100%;
  text-align: center;
}

.status-code {
  margin: 24px 0;
  font-size: 40px;
  font-weight: 700;
  color: #2457d6;
}

.status-card h1 {
  font-size: 24px;
}

.status-card p {
  line-height: 1.8;
  margin-bottom: 28px;
}

.status-card a {
  margin: 4px;
}
</style>