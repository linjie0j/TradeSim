import { createRouter, createWebHistory } from 'vue-router'
import { useAuth } from '../composables/useAuth'
import { safeDestination } from './destination'

const router = createRouter({
  history: createWebHistory(),

  routes: [
    {
      path: '/',
      component: () => import('../layouts/MainLayout.vue'),

      meta: {
        requiresAuth: true
      },

      children: [
        {
          path: '',
          redirect: '/home'
        },
        {
          path: 'home',
          name: 'home',
          component: () => import('../views/home/HomeView.vue'),
          meta: {
            title: '首页概览'
          }
        },
        {
          path: 'portfolio', name: 'portfolio',
          component: () => import('../views/portfolio/PortfolioView.vue'),
          meta: { title: '资产总览' }
        },
        {
          path: 'account',
          name: 'account',
          component: () => import('../views/account/AccountView.vue'),
          meta: {
            title: '模拟证券账户'
          }
        },
        {
          path: 'funds',
          name: 'funds',
          component: () => import('../views/fund/FundView.vue'),
          meta: {
            title: '资金管理'
          }
        },
        {
          path: 'market',
          name: 'market',
          component: () => import('../views/market/MarketListView.vue'),
          meta: {
            title: '证券行情'
          }
        },
        {
          path: 'market/:securityId',
          name: 'market-detail',
          component: () => import('../views/market/MarketDetailView.vue'),
          meta: {
            title: '证券详情'
          }
        },
        {
          path: 'watchlist',
          name: 'watchlist',
          component: () => import('../views/market/WatchlistView.vue'),
          meta: { title: '自选证券' }
        },
        {
          path: 'trade', name: 'trade',
          component: () => import('../views/order/TradeView.vue'),
          meta: { title: '模拟交易' }
        },
        {
          path: 'orders', name: 'orders',
          component: () => import('../views/order/OrdersView.vue'),
          meta: { title: '交易委托' }
        },
        {
          path: 'positions', name: 'positions',
          component: () => import('../views/position/PositionsView.vue'),
          meta: { title: '证券持仓' }
        },
        {
          path: 'trades', name: 'trades',
          component: () => import('../views/trade/TradesView.vue'),
          meta: { title: '成交记录' }
        },
        {
          path: 'profile',
          name: 'profile',
          component: () => import('../views/user/ProfileView.vue'),
          meta: {
            title: '个人中心'
          }
        }
      ]
    },

    {
      path: '/login',
      name: 'login',
      component: () => import('../views/auth/LoginView.vue'),
      meta: {
        title: '用户登录',
        guestOnly: true
      }
    },

    {
      path: '/register',
      name: 'register',
      component: () => import('../views/auth/RegisterView.vue'),
      meta: {
        title: '用户注册',
        guestOnly: true
      }
    },

    {
      path: '/unavailable',
      name: 'unavailable',
      component: () => import('../views/StatusView.vue'),
      meta: {
        title: '访问异常'
      }
    },

    {
      path: '/:pathMatch(.*)*',
      redirect: '/home'
    }
  ]
})

router.beforeEach(async to => {
  if (!to.meta.requiresAuth && !to.meta.guestOnly) {
    return true
  }

  const { refreshUser, sessionIssue } = useAuth()

  try {
    const user = await refreshUser()

    // 未登录访问受保护页面
    if (to.meta.requiresAuth && !user) {
      return {
        name: 'login',
        query: {
          reason: sessionIssue.value || 'required',
          next: safeDestination(to.name)
        }
      }
    }

    // 已登录用户无需重复登录或注册
    if (to.meta.guestOnly && user) {
      return {
        name: safeDestination(to.query.next)
      }
    }

    return true
  } catch (error) {
    // 后端暂时不可用时仍允许显示登录页面
    if (to.meta.guestOnly) return true

    return {
      name: 'unavailable',
      query: {
        reason: error.code === 1008
          ? 'forbidden'
          : 'unavailable',
        next: safeDestination(to.name)
      }
    }
  }
})

router.afterEach((to, from, failure) => {
  if (!failure) {
    document.title =
      `${to.meta.title || '证券模拟交易系统'} | TradeSim`
  }
})

export default router
