/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  test: {
    environment: 'jsdom',
    // Testing Library가 테스트마다 렌더 결과를 자동으로 정리(cleanup)하려면 전역 afterEach가 필요하다
    globals: true,
  },
})
