import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const port = Number(env.VITE_PORT || 3000);
  const paymentTarget = env.VITE_PAYMENT_URL || 'http://localhost:8081';
  const coreTarget = env.VITE_CORE_URL || 'http://localhost:8082';
  const notificationTarget = env.VITE_NOTIFICATION_URL || 'http://localhost:8083';
  const auditTarget = env.VITE_AUDIT_URL || 'http://localhost:8084';

  return {
    plugins: [react(), tailwindcss()],
    build: {
      rollupOptions: {
        output: {
          manualChunks: {
            three: ['three'],
          },
        },
      },
    },
    server: {
      port,
      strictPort: true,
      proxy: {
        // payment-service (:8081)
        '/api/v1/transfers': {
          target: paymentTarget,
          changeOrigin: true,
        },
        '/api/v1/approvals': {
          target: paymentTarget,
          changeOrigin: true,
        },
        '/api/v1/reconciler': {
          target: paymentTarget,
          changeOrigin: true,
        },
        '/api/v1/outbox': {
          target: paymentTarget,
          changeOrigin: true,
        },
        '/api/v1/reconciliation': {
          target: paymentTarget,
          changeOrigin: true,
        },
        '/api/v1/resilience': {
          target: paymentTarget,
          changeOrigin: true,
        },

        // mock-core-esb (:8082)
        '/core': {
          target: coreTarget,
          changeOrigin: true,
        },
        '/chaos': {
          target: coreTarget,
          changeOrigin: true,
        },

        // notification-service (:8083)
        '/api/v1/inbox': {
          target: notificationTarget,
          changeOrigin: true,
        },
        '/api/v1/notifications': {
          target: notificationTarget,
          changeOrigin: true,
        },
        '/ws': {
          target: notificationTarget,
          changeOrigin: true,
          ws: true,
        },

        // audit-service (:8084)
        '/api/v1/audit': {
          target: auditTarget,
          changeOrigin: true,
        },

        // Actuator health & metrics proxies
        '/ops/payment/actuator': {
          target: paymentTarget,
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/ops\/payment/, ''),
        },
        '/ops/core/actuator': {
          target: coreTarget,
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/ops\/core/, ''),
        },
        '/ops/notification/actuator': {
          target: notificationTarget,
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/ops\/notification/, ''),
        },
        '/ops/audit/actuator': {
          target: auditTarget,
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/ops\/audit/, ''),
        },
      },
    },
  };
});
