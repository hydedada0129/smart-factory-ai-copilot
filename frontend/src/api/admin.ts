/* Responsibility: typed calls for CSV imports and the audit log. */
import { getJson, post, type Page } from './http'

export type ImportType = 'EQUIPMENT_EVENTS' | 'MEASUREMENTS' | 'LOT_RUNS'
export type ImportStatus = 'PROCESSING' | 'COMPLETED' | 'COMPLETED_WITH_REJECTIONS' | 'FAILED'

export interface ImportBatch {
  id: number
  type: ImportType
  fileName: string
  status: ImportStatus
  submittedBy: string
  totalRows: number
  acceptedRows: number
  duplicateRows: number
  rejectedRows: number
  errorCode: string | null
  errorMessage: string | null
  createdAt: string
  finishedAt: string | null
}

export interface ImportDetail {
  batch: ImportBatch
  rejectionSummary: { reason: string; count: number }[]
  rejections: { rowNumber: number; reason: string; message: string; raw: Record<string, string> }[]
  timeline: { stage: string; message: string; at: string }[]
}

export interface AuditEntry {
  id: number
  occurredAt: string
  username: string | null
  action: string
  targetType: string | null
  targetId: string | null
  outcome: 'SUCCESS' | 'DENIED' | 'FAILED'
  sourceIp: string | null
  details: Record<string, unknown>
}

export function uploadCsv(type: ImportType, file: File) {
  const form = new FormData()
  form.append('type', type)
  form.append('file', file)
  return post<ImportDetail>('/api/imports', form)
}

export const fetchImports = (page: number) => getJson<Page<ImportBatch>>('/api/imports', { page })
export const fetchImport = (id: number) => getJson<ImportDetail>(`/api/imports/${id}`)
export const fetchAuditLog = (page: number) => getJson<Page<AuditEntry>>('/api/audit-logs', { page })
