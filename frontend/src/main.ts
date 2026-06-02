import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import { useAuthStore } from './stores/auth'
import './style.css'

async function bootstrap(): Promise<void> {
  const app = createApp(App)
  const pinia = createPinia()
  app.use(pinia)
  app.use(router)

  // Mount first so the spinner in App.vue shows immediately while auth initializes.
  // The router guard waits for auth.ready before checking authentication state.
  app.mount('#app')

  const auth = useAuthStore()
  await auth.init()
}

bootstrap()
