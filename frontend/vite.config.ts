import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// The UI calls /api on its own origin; in development Vite forwards it to the backend.
const backend = process.env.BACKEND_URL ?? 'http://localhost:8080';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': { target: backend, changeOrigin: true } },
  },
  preview: {
    port: 4173,
    proxy: { '/api': { target: backend, changeOrigin: true } },
  },
});
