import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': {
        target: process.env.TRADESIM_VITE_API_TARGET || 'http://localhost:8080',
        changeOrigin: false
      }
    }
  }
})