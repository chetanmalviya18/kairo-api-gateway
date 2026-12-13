import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useAppSelector } from '@/app/hooks'
import {
  getAccessEvents,
  getAnalyticsSummary,
  getRouteMetrics,
  getTraceByCorrelationId,
} from '@/features/analytics/analyticsApi'
import { getOrganizations } from '@/features/organizations/organizationApi'
import { parseApiError } from '@/lib/errorHandler'
import FormErrorBanner from '@/components/common/FormErrorBanner'

const ROUTE_PAGE_SIZE = 10
const EVENT_PAGE_SIZE = 20

const OUTCOME_FILTERS = [
  '',
  'SUCCESS',
  'IDEMPOTENCY_REPLAY',
  'RATE_LIMIT_EXCEEDED',
  'UNAUTHORIZED',
  'FORBIDDEN',
  'NOT_FOUND',
  'METHOD_NOT_ALLOWED',
  'PAYLOAD_TOO_LARGE',
  'POLICY_UNAVAILABLE',
  'TARGET_TIMEOUT',
  'TARGET_ERROR',
]

export default function AnalyticsPage() {
  const role = useAppSelector((s) => s.auth.role)
  const isPlatformAdmin = role === 'PLATFORM_ADMIN'

  const [selectedOrgId, setSelectedOrgId] = useState<string>('')
  const [sortBy, setSortBy] = useState<string>('latency')
  const [outcomeFilter, setOutcomeFilter] = useState<string>('')
  const [correlationInput, setCorrelationInput] = useState<string>('')
  const [activeTraceId, setActiveTraceId] = useState<string>('')
  const [routesPage, setRoutesPage] = useState(0)
  const [eventsPage, setEventsPage] = useState(0)

  const orgIdParam =
    isPlatformAdmin && selectedOrgId !== '' ? Number(selectedOrgId) : undefined

  const { data: organizations } = useQuery({
    queryKey: ['organizations-for-analytics'],
    queryFn: getOrganizations,
    enabled: isPlatformAdmin,
  })

  const summaryQuery = useQuery({
    queryKey: ['analytics-summary', orgIdParam],
    queryFn: () => getAnalyticsSummary({ organizationId: orgIdParam }),
  })

  const routesQuery = useQuery({
    queryKey: ['analytics-routes', orgIdParam, sortBy, routesPage],
    queryFn: () =>
      getRouteMetrics({
        organizationId: orgIdParam,
        sortBy,
        page: routesPage,
        size: ROUTE_PAGE_SIZE,
      }),
  })

  const eventsQuery = useQuery({
    queryKey: ['analytics-events', orgIdParam, outcomeFilter, activeTraceId, eventsPage],
    queryFn: () => {
      if (activeTraceId.trim() !== '') {
        return getTraceByCorrelationId(activeTraceId.trim(), eventsPage, EVENT_PAGE_SIZE)
      }
      return getAccessEvents({
        organizationId: orgIdParam,
        outcome: outcomeFilter || undefined,
        page: eventsPage,
        size: EVENT_PAGE_SIZE,
      })
    },
  })

  const summary = summaryQuery.data
  const routesData = routesQuery.data
  const eventsData = eventsQuery.data

  const handleRefreshAll = () => {
    summaryQuery.refetch()
    routesQuery.refetch()
    eventsQuery.refetch()
  }

  const handleTraceSearch = (e: React.FormEvent) => {
    e.preventDefault()
    setEventsPage(0)
    setActiveTraceId(correlationInput.trim())
  }

  const clearTrace = () => {
    setCorrelationInput('')
    setActiveTraceId('')
    setEventsPage(0)
  }

  const primaryError = summaryQuery.error || routesQuery.error || eventsQuery.error

  return (
    <section className="page-section space-y-6">
      <div className="section-heading">
        <div>
          <p className="eyebrow">OBSERVABILITY & TRAFFIC</p>
          <h1>Gateway analytics</h1>
          <p className="muted">
            Monitor request volume, route latency, rate-limit violations, idempotency replays, and distributed traces.
          </p>
        </div>

        <div className="flex items-center gap-3">
          {isPlatformAdmin && (
            <select
              aria-label="Filter by organization"
              className="rounded-md border border-line bg-paper px-3 py-2 text-xs text-ink"
              value={selectedOrgId}
              onChange={(e) => {
                setSelectedOrgId(e.target.value)
                setRoutesPage(0)
                setEventsPage(0)
              }}
            >
              <option value="">All organizations</option>
              {(organizations ?? []).map((org) => (
                <option key={org.id} value={org.id}>
                  {org.name} (#{org.id})
                </option>
              ))}
            </select>
          )}
          <button
            type="button"
            className="button button-quiet"
            onClick={handleRefreshAll}
            disabled={summaryQuery.isRefetching || routesQuery.isRefetching || eventsQuery.isRefetching}
          >
            {summaryQuery.isRefetching ? 'Refreshing…' : 'Refresh'}
          </button>
        </div>
      </div>

      {primaryError && (
        <FormErrorBanner error={parseApiError(primaryError, 'Failed to load analytics data')} />
      )}

      {/* Summary KPI Cards */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
        <div className="table-card p-4">
          <p className="eyebrow">TOTAL REQUESTS</p>
          <p className="text-2xl font-semibold text-ink mt-1">
            {summaryQuery.isLoading ? '—' : (summary?.totalRequests ?? 0).toLocaleString()}
          </p>
          <span className="text-xs text-muted">Across matched window</span>
        </div>

        <div className="table-card p-4">
          <p className="eyebrow">AVERAGE / MAX LATENCY</p>
          <p className="text-2xl font-semibold text-ink mt-1">
            {summaryQuery.isLoading ? '—' : `${summary?.averageLatencyMs ?? 0} ms`}
          </p>
          <span className="text-xs text-muted">
            Peak: {summaryQuery.isLoading ? '—' : `${summary?.maxLatencyMs ?? 0} ms`}
          </span>
        </div>

        <div className="table-card p-4">
          <p className="eyebrow">RATE-LIMIT VIOLATIONS</p>
          <p className="text-2xl font-semibold text-amber-700 mt-1">
            {summaryQuery.isLoading ? '—' : (summary?.rateLimitViolations ?? 0).toLocaleString()}
          </p>
          <span className="text-xs text-muted">HTTP 429 responses</span>
        </div>

        <div className="table-card p-4">
          <p className="eyebrow">IDEMPOTENCY REPLAYS</p>
          <p className="text-2xl font-semibold text-forest-2 mt-1">
            {summaryQuery.isLoading ? '—' : (summary?.idempotencyReplays ?? 0).toLocaleString()}
          </p>
          <span className="text-xs text-muted">Deduplicated POST retries</span>
        </div>
      </div>

      {/* Outcome Breakdown */}
      {summary && Object.keys(summary.outcomeBreakdown ?? {}).length > 0 && (
        <div className="table-card p-4">
          <p className="eyebrow mb-3">OUTCOME BREAKDOWN</p>
          <div className="flex flex-wrap gap-2">
            {Object.entries(summary.outcomeBreakdown).map(([outcome, count]) => (
              <button
                key={outcome}
                type="button"
                onClick={() => {
                  setActiveTraceId('')
                  setCorrelationInput('')
                  setEventsPage(0)
                  setOutcomeFilter((prev) => (prev === outcome ? '' : outcome))
                }}
                className={`inline-flex items-center gap-2 rounded-full border px-3 py-1 text-xs font-mono transition ${
                  outcomeFilter === outcome
                    ? 'border-forest-2 bg-forest-2 text-white'
                    : 'border-line bg-paper text-ink hover:border-forest-2'
                }`}
              >
                <span>{outcome}</span>
                <strong>{count}</strong>
              </button>
            ))}
          </div>
        </div>
      )}

      {/* Per-Route Latency & Errors Table */}
      <div className="table-card">
        <div className="table-toolbar flex items-center justify-between">
          <div>
            <strong className="text-sm text-ink">Route performance</strong>
            <p className="text-xs text-muted">Aggregated per routeId</p>
          </div>
          <select
            aria-label="Sort routes by"
            className="rounded-md border border-line bg-paper px-3 py-1.5 text-xs text-ink"
            value={sortBy}
            onChange={(e) => {
              setSortBy(e.target.value)
              setRoutesPage(0)
            }}
          >
            <option value="latency">Slowest avg latency</option>
            <option value="requests">Highest volume</option>
            <option value="errors">Most errors</option>
            <option value="rateLimits">Rate-limit hits</option>
          </select>
        </div>

        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                <th>Route ID</th>
                {isPlatformAdmin && <th>Org</th>}
                <th>Requests</th>
                <th>Avg Latency</th>
                <th>Max Latency</th>
                <th>Errors (4xx/5xx)</th>
                <th>Rate Limits</th>
                <th>Replays</th>
              </tr>
            </thead>
            <tbody>
              {routesQuery.isLoading ? (
                <tr>
                  <td colSpan={isPlatformAdmin ? 8 : 7} className="text-center py-8 text-muted">
                    Loading route metrics…
                  </td>
                </tr>
              ) : (routesData?.content ?? []).length === 0 ? (
                <tr>
                  <td colSpan={isPlatformAdmin ? 8 : 7} className="p-0">
                    <div className="empty-state">
                      <strong>No route traffic recorded yet</strong>
                      <span>Gateway access events will appear here once requests flow through Kairo.</span>
                    </div>
                  </td>
                </tr>
              ) : (
                routesData!.content.map((row) => (
                  <tr key={`${row.organizationId}-${row.routeId}`}>
                    <td>
                      <span className="font-mono text-xs font-semibold text-forest-2">{row.routeId}</span>
                    </td>
                    {isPlatformAdmin && (
                      <td>
                        <span className="font-mono text-xs text-muted">#{row.organizationId ?? '—'}</span>
                      </td>
                    )}
                    <td>{row.totalRequests.toLocaleString()}</td>
                    <td className="font-mono text-xs">{row.averageLatencyMs} ms</td>
                    <td className="font-mono text-xs text-muted">{row.maxLatencyMs} ms</td>
                    <td className="font-mono text-xs">{row.errorCount}</td>
                    <td className="font-mono text-xs">{row.rateLimitViolations}</td>
                    <td className="font-mono text-xs">{row.idempotencyReplays}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        {routesData && routesData.totalPages > 0 && (
          <div className="flex items-center justify-between px-4 py-3 border-t border-line text-xs text-muted">
            <span>
              Page {routesData.page + 1} of {routesData.totalPages} ({routesData.totalElements} routes)
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                className="button button-quiet py-1 px-2.5 h-auto min-h-0 text-xs"
                disabled={routesData.page === 0 || routesQuery.isLoading}
                onClick={() => setRoutesPage((p) => Math.max(0, p - 1))}
              >
                Previous
              </button>
              <button
                type="button"
                className="button button-quiet py-1 px-2.5 h-auto min-h-0 text-xs"
                disabled={routesData.last || routesQuery.isLoading}
                onClick={() => setRoutesPage((p) => p + 1)}
              >
                Next
              </button>
            </div>
          </div>
        )}
      </div>

      {/* Access Events & Correlation ID Trace Lookup */}
      <div className="table-card">
        <div className="table-toolbar flex flex-wrap items-center justify-between gap-3">
          <form onSubmit={handleTraceSearch} className="flex items-center gap-2 flex-1 min-w-[260px]">
            <label className="search-field flex-1">
              <span aria-hidden="true">⌕</span>
              <input
                placeholder="Trace by X-Correlation-Id…"
                value={correlationInput}
                onChange={(e) => setCorrelationInput(e.target.value)}
              />
            </label>
            <button type="submit" className="button button-quiet text-xs">
              Trace
            </button>
            {activeTraceId && (
              <button type="button" className="button button-quiet text-xs" onClick={clearTrace}>
                Clear
              </button>
            )}
          </form>

          {!activeTraceId && (
            <select
              aria-label="Filter by outcome"
              className="rounded-md border border-line bg-paper px-3 py-1.5 text-xs text-ink"
              value={outcomeFilter}
              onChange={(e) => {
                setOutcomeFilter(e.target.value)
                setEventsPage(0)
              }}
            >
              {OUTCOME_FILTERS.map((outcome) => (
                <option key={outcome || 'ALL'} value={outcome}>
                  {outcome || 'All outcomes'}
                </option>
              ))}
            </select>
          )}
        </div>

        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                <th>Method / Path</th>
                <th>Route</th>
                <th>Status</th>
                <th>Outcome</th>
                <th>Duration</th>
                <th>Correlation ID</th>
                <th>Occurred</th>
              </tr>
            </thead>
            <tbody>
              {eventsQuery.isLoading ? (
                <tr>
                  <td colSpan={7} className="text-center py-8 text-muted">
                    Loading access events…
                  </td>
                </tr>
              ) : (eventsData?.content ?? []).length === 0 ? (
                <tr>
                  <td colSpan={7} className="p-0">
                    <div className="empty-state">
                      <strong>No matching gateway events</strong>
                      <span>
                        {activeTraceId
                          ? `No events found for correlationId ${activeTraceId}.`
                          : 'Requests processed by smart-gateway-service will appear here.'}
                      </span>
                    </div>
                  </td>
                </tr>
              ) : (
                eventsData!.content.map((evt) => (
                  <tr key={evt.eventId}>
                    <td>
                      <div className="flex items-center gap-2">
                        <span className="font-mono text-[11px] font-semibold text-forest-2">
                          {evt.method}
                        </span>
                        <span className="font-mono text-xs text-ink">{evt.path}</span>
                      </div>
                    </td>
                    <td className="font-mono text-xs text-muted">{evt.routeId || '—'}</td>
                    <td className="font-mono text-xs">{evt.statusCode}</td>
                    <td>
                      <span
                        className={
                          evt.outcome === 'SUCCESS' || evt.outcome === 'IDEMPOTENCY_REPLAY'
                            ? 'status status-active'
                            : 'status status-suspended'
                        }
                      >
                        {evt.outcome}
                      </span>
                    </td>
                    <td className="font-mono text-xs">{evt.durationMs} ms</td>
                    <td>
                      <button
                        type="button"
                        onClick={() => {
                          setCorrelationInput(evt.correlationId)
                          setActiveTraceId(evt.correlationId)
                          setEventsPage(0)
                        }}
                        className="font-mono text-[11px] text-forest-2 underline-offset-2 hover:underline"
                        title="Filter by this correlation ID"
                      >
                        {evt.correlationId}
                      </button>
                    </td>
                    <td className="font-mono text-xs text-muted">
                      {new Date(evt.occurredAt).toLocaleString()}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        {eventsData && eventsData.totalPages > 0 && (
          <div className="flex items-center justify-between px-4 py-3 border-t border-line text-xs text-muted">
            <span>
              Page {eventsData.page + 1} of {eventsData.totalPages} ({eventsData.totalElements} events)
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                className="button button-quiet py-1 px-2.5 h-auto min-h-0 text-xs"
                disabled={eventsData.page === 0 || eventsQuery.isLoading}
                onClick={() => setEventsPage((p) => Math.max(0, p - 1))}
              >
                Previous
              </button>
              <button
                type="button"
                className="button button-quiet py-1 px-2.5 h-auto min-h-0 text-xs"
                disabled={eventsData.last || eventsQuery.isLoading}
                onClick={() => setEventsPage((p) => p + 1)}
              >
                Next
              </button>
            </div>
          </div>
        )}
      </div>
    </section>
  )
}
