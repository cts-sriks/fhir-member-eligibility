// defineConfig from vitest/config, not vite — the `test` block below is Vitest's, and
// vite's own UserConfig does not declare it.
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    // The SPA is served separately in dev; proxy keeps the browser same-origin so the bearer token
    // is not exposed to a cross-origin preflight path.
    proxy: { '/api': { target: 'http://localhost:8080', changeOrigin: true } },
  },
  test: {
    globals: true,
    environment: 'jsdom',
    setupFiles: ['./src/test-setup.ts'],
    // Playwright owns tests/e2e; vitest must not try to run them.
    exclude: ['node_modules', 'dist', 'tests/e2e/**'],
  },
});
