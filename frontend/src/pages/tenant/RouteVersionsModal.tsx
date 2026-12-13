import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createPortal } from 'react-dom'
import { getRouteVersions, rollbackRoute } from '@/features/routes/routeApi'
import { RotateCcw, X } from 'lucide-react'
import { parseApiError, type ParsedApiError } from '@/lib/errorHandler'
import FormErrorBanner from '@/components/common/FormErrorBanner'

interface Props {
  isOpen: boolean
  onClose: () => void
  routePk?: number
  routeId: string
  routeName?: string
  currentVersion?: number
}

export default function RouteVersionsModal({
  isOpen,
  onClose,
  routePk,
  routeId,
  routeName,
  currentVersion,
}: Props) {
  const queryClient = useQueryClient()
  const [rollbackError, setRollbackError] = useState<ParsedApiError | null>(null)

  const { data: versions = [], isLoading } = useQuery({
    queryKey: ['route-versions', routeId],
    queryFn: () => getRouteVersions(routeId),
    enabled: isOpen && !!routeId,
  })

  const rollbackMutation = useMutation({
    mutationFn: (versionNumber: number) => rollbackRoute(routePk!, versionNumber),
    onSuccess: () => {
      setRollbackError(null)
      queryClient.invalidateQueries({ queryKey: ['routes'] })
      queryClient.invalidateQueries({ queryKey: ['route', routePk] })
      queryClient.invalidateQueries({ queryKey: ['route-versions', routeId] })
      queryClient.invalidateQueries({ queryKey: ['tenant-audit-records'] })
      onClose()
    },
    onError: (err: any) => {
      setRollbackError(parseApiError(err, 'Failed to roll back route version'))
    },
  })

  if (!isOpen) return null

  const formatSnapshot = (snapshot: string) => {
    try {
      return JSON.stringify(JSON.parse(snapshot), null, 2)
    } catch {
      return snapshot
    }
  }

  return createPortal(
    <div className="modal-overlay" onClick={onClose}>
      <div className="modal-card modal-wide" onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <div>
            <p className="eyebrow">CONFIGURATION HISTORY</p>
            <h2>Route versions</h2>
            <p className="muted text-xs font-mono">{routeId} {routeName ? `• ${routeName}` : ''}</p>
          </div>
          <button className="icon-button" type="button" onClick={onClose} aria-label="Close">
            <X size={18} />
          </button>
        </div>

        <FormErrorBanner error={rollbackError} className="mb-4" />

        {isLoading ? (
          <div className="py-12 text-center text-muted text-xs animate-pulse">
            Loading route versions…
          </div>
        ) : versions.length === 0 ? (
          <div className="empty-state">
            <strong>No previous versions</strong>
            <span>Initial version is currently active.</span>
          </div>
        ) : (
          <div className="timeline">
            {versions.map((ver) => (
              <div key={ver.id} className="timeline-item">
                <div>
                  <div className="flex items-center gap-2">
                    <h3>Version {ver.versionNumber}</h3>
                    <span className="status status-active text-[9px] py-0 px-2">
                      {ver.changeType}
                    </span>
                    {routePk != null &&
                      ver.versionNumber !== currentVersion &&
                      ver.changeType !== 'DELETED' && (
                        <button
                          type="button"
                          disabled={rollbackMutation.isPending}
                          onClick={() => {
                            if (
                              window.confirm(
                                `Roll back route "${routeId}" to version ${ver.versionNumber}?`
                              )
                            ) {
                              rollbackMutation.mutate(ver.versionNumber)
                            }
                          }}
                          className="button button-quiet py-0.5 px-2 h-auto min-h-0 text-[11px] inline-flex items-center gap-1"
                        >
                          <RotateCcw size={11} />
                          <span>Rollback</span>
                        </button>
                      )}
                  </div>
                  <p>Configuration updated ({ver.changeType})</p>

                  <details>
                    <summary>View configuration snapshot</summary>
                    <pre>{formatSnapshot(ver.configurationSnapshot)}</pre>
                  </details>
                </div>

                <time>{new Date(ver.createdAt).toLocaleString()}</time>
              </div>
            ))}
          </div>
        )}

        <div className="modal-actions">
          <button className="button button-primary" type="button" onClick={onClose}>
            Done
          </button>
        </div>
      </div>
    </div>,
    document.body
  )
}
