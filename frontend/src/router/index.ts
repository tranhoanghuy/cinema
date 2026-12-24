import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { watch } from 'vue'
import { useAuthStore } from '@/stores/auth'

declare module 'vue-router' {
  interface RouteMeta {
    requiresAuth?: boolean
  }
}

const routes: RouteRecordRaw[] = [
  {
    path: '/',
    component: () => import('@/layouts/DefaultLayout.vue'),
    children: [
      { path: '',           name: 'Home',        component: () => import('@/pages/Home.vue') },
      { path: 'movies/:id', name: 'MovieDetail', component: () => import('@/pages/MovieDetail.vue') },
      { path: 'cinemas',      name: 'Cinemas',      component: () => import('@/pages/CinemaList.vue') },
      { path: 'cinemas/:id', name: 'CinemaDetail', component: () => import('@/pages/CinemaDetail.vue') },
      {
        path: 'showtime/:id/seats',
        name: 'SeatSelection',
        component: () => import('@/pages/SeatSelection.vue'),
        meta: { requiresAuth: true }
      },
      {
        path: 'booking/checkout',
        name: 'Checkout',
        component: () => import('@/pages/BookingCheckout.vue'),
        meta: { requiresAuth: true }
      },
      {
        path: 'booking/:id/confirmation',
        name: 'BookingConfirmation',
        component: () => import('@/pages/BookingConfirmation.vue'),
        meta: { requiresAuth: true }
      },
      {
        path: 'mock-psp/booking/:bookingId',
        name: 'MockPsp',
        component: () => import('@/pages/MockPsp.vue'),
        meta: { requiresAuth: true }
      },
      {
        path: 'my/bookings',
        name: 'MyBookings',
        component: () => import('@/pages/MyBookings.vue'),
        meta: { requiresAuth: true }
      },
      {
        path: 'my/tickets',
        name: 'MyTickets',
        component: () => import('@/pages/MyTickets.vue'),
        meta: { requiresAuth: true }
      },
      {
        path: 'my/profile',
        name: 'Profile',
        component: () => import('@/pages/Profile.vue'),
        meta: { requiresAuth: true }
      }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(_to, _from, saved) {
    return saved || { top: 0, behavior: 'smooth' }
  }
})

router.beforeEach(async (to) => {
  if (!to.meta.requiresAuth) return true

  const auth = useAuthStore()

  // Wait for Keycloak to finish initializing before checking auth state.
  // Without this, the guard fires before auth.init() completes and always
  // sees isAuthenticated=false, so login() would be called before keycloak
  // is even instantiated (no-op), leaving protected routes inaccessible.
  if (!auth.ready) {
    await new Promise<void>(resolve => {
      const stop = watch(
        () => auth.ready,
        ready => { if (ready) { stop(); resolve() } },
        { immediate: true }
      )
    })
  }

  if (!auth.isAuthenticated) {
    // Use to.path (not to.fullPath) to avoid forwarding Keycloak code/state
    // params as part of the redirect URI if the guard fires mid-auth-callback.
    auth.login(window.location.origin + to.path)
    return false
  }
  return true
})

export default router
