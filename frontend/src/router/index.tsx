import { createBrowserRouter, RouterProvider, Navigate } from 'react-router-dom'
import { useAppSelector } from '@/app/hooks'
import ProtectedRoute from './ProtectedRoute'

import LoginPage from '@/pages/LoginPage'

import PlatformLayout from '@/pages/platform/PlatformLayout'
import OrganizationsPage from '@/pages/platform/OrganizationsPage'
import OrganizationDetailPage from '@/pages/platform/OrganizationDetailPage'
import TenantAdminsPage from '@/pages/platform/TenantAdminsPage'

import TenantLayout from '@/pages/tenant/TenantLayout'
import TenantOrganizationPage from '@/pages/tenant/TenantOrganizationPage'
import RoutesPage from '@/pages/tenant/RoutesPage'
import HeaderRulesPage from '@/pages/tenant/HeaderRulesPage'
import TenantAuditRecordsPage from '@/pages/tenant/TenantAuditRecordsPage'
import AnalyticsPage from '@/pages/AnalyticsPage'

function getDefaultRouteForRole(role: string | null) {
  if (role === 'PLATFORM_ADMIN') return '/platform'
  if (role === 'TENANT_ADMIN') return '/tenant'
  return '/unauthorized'
}

function PublicOnlyRoute({ children }: { children: React.ReactNode }) {
  const { token, role } = useAppSelector((s) => s.auth)
  if (token) {
    return <Navigate to={getDefaultRouteForRole(role)} replace />
  }
  return <>{children}</>
}

function RootRedirect() {
  const { token, role } = useAppSelector((s) => s.auth)
  if (token) {
    return <Navigate to={getDefaultRouteForRole(role)} replace />
  }
  return <Navigate to="/login" replace />
}

const router = createBrowserRouter([
  {
    path: '/login',
    element: (
      <PublicOnlyRoute>
        <LoginPage />
      </PublicOnlyRoute>
    ),
  },
  { path: '/unauthorized', element: <div className="p-8 text-red-500">403 — Unauthorized</div> },

  // Platform Admin routes
  {
    element: <ProtectedRoute allowedRoles={['PLATFORM_ADMIN']} />,
    children: [
      {
        path: '/platform',
        element: <PlatformLayout />,
        children: [
          { index: true, element: <Navigate to="organizations" replace /> },
          { path: 'organizations', element: <OrganizationsPage /> },
          { path: 'organizations/:orgId', element: <OrganizationDetailPage /> },
          { path: 'organizations/:orgId/admins', element: <TenantAdminsPage /> },
          { path: 'organizations/:orgId/admin', element: <TenantAdminsPage /> },
          { path: 'analytics', element: <AnalyticsPage /> },
        ],
      },
    ],
  },

  // Tenant Admin routes
  {
    element: <ProtectedRoute allowedRoles={['TENANT_ADMIN']} />,
    children: [
      {
        path: '/tenant',
        element: <TenantLayout />,
        children: [
          { index: true, element: <Navigate to="routes" replace /> },
          { path: 'routes', element: <RoutesPage /> },
          { path: 'routes/:routeId/header-rules', element: <HeaderRulesPage /> },
          { path: 'routes/:routeId/headers', element: <HeaderRulesPage /> },
          { path: 'organization', element: <TenantOrganizationPage /> },
          { path: 'audit-records', element: <TenantAuditRecordsPage /> },
          { path: 'analytics', element: <AnalyticsPage /> },
        ],
      },
    ],
  },

  // Default redirect
  { path: '/', element: <RootRedirect /> },
  { path: '*', element: <div className="p-8 text-gray-500">404 — Not Found</div> },
])

export default function AppRouter() {
  return <RouterProvider router={router} />
}
