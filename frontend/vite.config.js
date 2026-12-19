import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';

// Vite settings: https://vite.dev/config/
// Environment values come from the .env file. Create it once with: cp .env.example .env
export default defineConfig(({ command, mode }) => {
  // Load every variable from .env, including the ones without the VITE_ prefix.
  // Only VITE_ variables reach the browser code. The others (like API_GATEWAY_URL) are used here only.
  const env = loadEnv(mode, process.cwd(), '');

  // Stop early with a clear message instead of starting an app that cannot reach the backend.
  // (Unit tests run in "test" mode and do not need these values.)
  if (mode !== 'test') {
    requireVariable(env, 'VITE_API_BASE_URL');
    if (command === 'serve') {
      requireVariable(env, 'API_GATEWAY_URL');
    }
  }

  // The browser sends API calls to this Vite server (same address as the page, so the backend needs no
  // CORS setup), and Vite forwards every /api request to the API gateway.
  const apiProxy = {
    '/api': {
      target: env.API_GATEWAY_URL,
      changeOrigin: true,
    },
  };

  return {
    plugins: [react(), tailwindcss()],
    server: {
      port: 5173,
      proxy: apiProxy,
    },
    // `npm run preview` (serves the production build locally) forwards API calls the same way.
    preview: {
      port: 4173,
      proxy: apiProxy,
    },
  };
});

function requireVariable(env, name) {
  if (!env[name]) {
    throw new Error(`${name} is not set. Copy .env.example to .env (see frontend/README.md).`);
  }
}
