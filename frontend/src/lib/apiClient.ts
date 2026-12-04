import axios from 'axios'
import { store } from '@/app/store'
import { logout } from '@/features/auth/authSlice'

const apiClient = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8081',
  headers: {
    'Content-Type': 'application/json',
  },
})

// Attach JWT token to every request (X-Correlation-ID must come from the caller/client, not generated here)
apiClient.interceptors.request.use((config) => {
  const token = localStorage.getItem('kairo_token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }

  return config
})

// Handle 401 — clear auth state and redirect to login (only for authenticated session requests, not auth/login)
apiClient.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error.response?.status === 401) {
      const isLoginRequest = error.config?.url?.includes('/auth/login')
      const isAlreadyOnLoginPage = typeof window !== 'undefined' && window.location.pathname === '/login'

      if (!isLoginRequest) {
        store.dispatch(logout())
        if (!isAlreadyOnLoginPage) {
          window.location.href = '/login'
        }
      }
    }
    return Promise.reject(error)
  }
)

export default apiClient

