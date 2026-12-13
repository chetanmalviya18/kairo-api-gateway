import axios from 'axios'
import { store } from '@/app/store'
import { logout } from '@/features/auth/authSlice'

const analyticsClient = axios.create({
  baseURL: import.meta.env.VITE_ANALYTICS_BASE_URL ?? 'http://localhost:8082',
  headers: {
    'Content-Type': 'application/json',
  },
})

analyticsClient.interceptors.request.use((config) => {
  const token = localStorage.getItem('kairo_token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

analyticsClient.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error.response?.status === 401) {
      const isAlreadyOnLoginPage =
        typeof window !== 'undefined' && window.location.pathname === '/login'
      store.dispatch(logout())
      if (!isAlreadyOnLoginPage) {
        window.location.href = '/login'
      }
    }
    return Promise.reject(error)
  }
)

export default analyticsClient
