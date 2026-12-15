import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': { target: 'http://127.0.0.1:8080', changeOrigin: true },
      '/v1': { target: 'http://127.0.0.1:8080', changeOrigin: true },
      '/v4': { target: 'http://127.0.0.1:8080', changeOrigin: true, ws: true },
      '/actuator': { target: 'http://127.0.0.1:8080', changeOrigin: true }
    }
  },
  build: {
    target: 'es2022'
  }
});
