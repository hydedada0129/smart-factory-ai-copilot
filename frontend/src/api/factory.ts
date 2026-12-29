/* Responsibility: typed calls for equipment, alarms, dashboard and lots. Shapes follow docs/api-contract.md. */
import { getJson, post, type Page } from './http'

export type EquipmentStatus = 'RUNNING' | 'IDLE' | 'DOWN' | 'MAINTENANCE'
export type AlarmStatus = 'RAISED' | 'ACKNOWLEDGED' | 'CLEARED'
export type Severity = 'WARNING' | 'CRITICAL'

/** Factory days, YYYY-MM-DD, both included. */
export interface DateRange {
  from: string
  to: string
}

export interface Equipment {
  id: number
  code: string
  name: string
  type: string
  location: string
  temperatureMax: number
  vibrationMax: number
  status: EquipmentStatus | null
  statusSince: string | null
}

export interface StatusPeriod {
  status: EquipmentStatus
  startedAt: string
  endedAt: string | null
}

export interface MeasurementTrend extends DateRange {
  temperatureMax: number
  vibrationMax: number
  points: { at: string; temperatureC: number; vibrationMmS: number }[]
}

export interface AlarmPeriod {
  id: number
  code: string
  name: string
  severity: Severity
  raisedAt: string
  conditionEndedAt: string | null
}

export interface Alarm extends AlarmPeriod {
  equipmentId: number
  equipmentCode: string
  status: AlarmStatus
  acknowledgedAt: string | null
  acknowledgedBy: string | null
  clearedAt: string | null
  clearedBy: string | null
  note: string | null
}

export interface ParetoItem {
  key: string
  label: string
  count: number
  cumulativePercent: number
}

export interface YieldPoint {
  date: string
  runs: number
  unitsTotal: number
  unitsPassed: number
  yieldPercent: number | null
}

export interface Lot {
  id: number
  code: string
  productCode: string
  productName: string
  quantity: number
  runs: number
  startedAt: string | null
  endedAt: string | null
  yieldPercent: number | null
}

export interface LotRun {
  stepNo: number
  equipmentId: number
  equipmentCode: string
  equipmentName: string
  startedAt: string
  endedAt: string
  unitsTotal: number
  unitsPassed: number
  yieldPercent: number
  alarms: AlarmPeriod[]
}

export interface AlarmQuery extends Partial<DateRange> {
  equipmentId?: number | string
  status?: string
  severity?: string
  page?: number
  size?: number
}

export const fetchEquipment = () => getJson<Equipment[]>('/api/equipment')
export const fetchStatusHistory = (id: number, r: DateRange) =>
  getJson<DateRange & { periods: StatusPeriod[] }>(`/api/equipment/${id}/status-history`, { ...r })
export const fetchMeasurements = (id: number, r: DateRange) =>
  getJson<MeasurementTrend>(`/api/equipment/${id}/measurements`, { ...r })

export const fetchAlarms = (q: AlarmQuery) => getJson<Page<Alarm>>('/api/alarms', { ...q })
export const acknowledgeAlarm = (id: number) => post<Alarm>(`/api/alarms/${id}/acknowledge`)
export const clearAlarm = (id: number, note: string) => post<Alarm>(`/api/alarms/${id}/clear`, { note })

export const fetchAlarmPareto = (groupBy: 'CODE' | 'EQUIPMENT', r: DateRange) =>
  getJson<{ total: number; items: ParetoItem[] }>('/api/dashboard/alarm-pareto', { groupBy, ...r })
export const fetchYieldTrend = (r: DateRange) =>
  getJson<{ unitsTotal: number; yieldPercent: number | null; points: YieldPoint[] }>('/api/dashboard/yield-trend', { ...r })

export const fetchLots = (search: string, page: number) => getJson<Page<Lot>>('/api/lots', { search, page })
export const fetchLotTrace = (code: string) =>
  getJson<{ lot: Lot; runs: LotRun[] }>(`/api/lots/${encodeURIComponent(code)}/trace`)
