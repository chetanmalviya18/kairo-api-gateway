import analyticsClient from '@/lib/analyticsClient'

export interface AnalyticsSummary {
  totalRequests: number
  averageLatencyMs: number
  maxLatencyMs: number
  rateLimitViolations: number
  idempotencyReplays: number
  outcomeBreakdown: Record<string, number>
}

export interface RouteMetrics {
  routeId: string
  organizationId: number | null
  totalRequests: number
  averageLatencyMs: number
  maxLatencyMs: number
  errorCount: number
  rateLimitViolations: number
  idempotencyReplays: number
}

export interface AccessEvent {
  eventId: string
  correlationId: string
  organizationId: number | null
  routeId: string | null
  method: string
  path: string
  statusCode: number
  outcome: string
  durationMs: number
  rateLimitExceeded: boolean
  idempotencyReplayed: boolean
  occurredAt: string
}

export interface PagedAnalyticsResponse<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  last: boolean
}

export interface AnalyticsQueryParams {
  organizationId?: number
  from?: string
  to?: string
}

export async function getAnalyticsSummary(
  params: AnalyticsQueryParams = {}
): Promise<AnalyticsSummary> {
  const { data } = await analyticsClient.get<AnalyticsSummary>('/api/analytics/summary', {
    params,
  })
  return data
}

export async function getRouteMetrics(
  params: AnalyticsQueryParams & { sortBy?: string; page?: number; size?: number } = {}
): Promise<PagedAnalyticsResponse<RouteMetrics>> {
  const { data } = await analyticsClient.get<PagedAnalyticsResponse<RouteMetrics>>(
    '/api/analytics/routes',
    { params }
  )
  return data
}

export async function getAccessEvents(
  params: AnalyticsQueryParams & {
    routeId?: string
    outcome?: string
    page?: number
    size?: number
  } = {}
): Promise<PagedAnalyticsResponse<AccessEvent>> {
  const { data } = await analyticsClient.get<PagedAnalyticsResponse<AccessEvent>>(
    '/api/analytics/events',
    { params }
  )
  return data
}

export async function getTraceByCorrelationId(
  correlationId: string,
  page = 0,
  size = 20
): Promise<PagedAnalyticsResponse<AccessEvent>> {
  const { data } = await analyticsClient.get<PagedAnalyticsResponse<AccessEvent>>(
    `/api/analytics/traces/${encodeURIComponent(correlationId)}`,
    { params: { page, size } }
  )
  return data
}
