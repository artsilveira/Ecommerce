import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

const frontendOrigin = 'http://127.0.0.1:5173'
const backendOrigin = 'http://127.0.0.1:8080'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    host: '127.0.0.1', port: 5173, strictPort: true,
    proxy: {
      '/api': {
        target: backendOrigin,
        configure(proxy) {
          proxy.on('proxyReq', (proxyRequest, request) => {
            // Only the exact local UI origin is mapped; foreign origins remain rejected by Java.
            if (request.headers.origin === frontendOrigin) proxyRequest.setHeader('Origin', backendOrigin)
          })
        },
      },
      '/health': backendOrigin,
    },
  },
  preview: { host: '127.0.0.1', port: 4173, strictPort: true },
})
