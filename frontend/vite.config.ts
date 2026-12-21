import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '..', ['SERVER_PORT', 'BACKEND_ORIGIN'])
  const target = env.BACKEND_ORIGIN || `http://127.0.0.1:${env.SERVER_PORT || '8080'}`
  return {
    plugins: [vue()],
    server: { host: '127.0.0.1', strictPort: true, proxy: {
      '/api': { target, changeOrigin: true },
      '/chat': { target, ws: true, changeOrigin: true },
    } },
  }
})
