// All settings from the .env file, in one place.
// Import `config` from here instead of reading import.meta.env in other files.
// What each setting means is explained in .env.example.

export const config = {
  appName: import.meta.env.VITE_APP_NAME || 'Cartwise',
  apiBaseUrl: import.meta.env.VITE_API_BASE_URL,
  apiTimeoutMs: Number(import.meta.env.VITE_API_TIMEOUT_MS) || 30000,
  chatTimeoutMs: Number(import.meta.env.VITE_CHAT_TIMEOUT_MS) || 300000,
};
