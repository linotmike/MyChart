import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    proxy: {
      '/api': 'http://127.0.0.1:8080',
      // Connected EMRs' FHIR endpoint, so it can be tried against a local backend too.
      '/fhir': 'http://127.0.0.1:8080',
    },
  },
});
