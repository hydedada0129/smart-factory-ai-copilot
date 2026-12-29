/* Responsibility: how numbers, days and times are shown. Times are always in the factory's time zone. */

let timeZone = 'Asia/Taipei'
export function setTimeZone(zone: string) {
  timeZone = zone
}
export const factoryTimeZone = () => timeZone

export const pct = (v: number | null) => (v === null ? '–' : `${v.toFixed(2)}%`)
export const int = (v: number) => v.toLocaleString('en-US')

/** 'EQUIPMENT_EVENTS' -> 'Equipment events' */
export const words = (code: string) => {
  const text = code.replaceAll('_', ' ').toLowerCase()
  return text.charAt(0).toUpperCase() + text.slice(1)
}

/** 'Dec 27, 14:05', or '–' for nothing. */
export const dateTime = (iso: string | null) =>
  iso
    ? new Date(iso).toLocaleString('en-US', { timeZone, month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
    : '–'

/** '3 h 20 min' between two times; until now if there is no end. */
export const duration = (from: string, to: string | null) => {
  const minutes = Math.max(0, Math.round(((to ? Date.parse(to) : Date.now()) - Date.parse(from)) / 60_000))
  if (minutes < 60) return `${minutes} min`
  if (minutes < 48 * 60) return `${Math.floor(minutes / 60)} h ${minutes % 60} min`
  return `${Math.floor(minutes / 1440)} days`
}

/** '2026-11-02' -> 'Nov 2'. A calendar day, so no time zone is involved. */
export const shortDate = (day: string) =>
  new Date(`${day}T00:00:00Z`).toLocaleDateString('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' })

/** Today's date in the factory, moved by a number of days. */
export const factoryDay = (offset = 0) => {
  const today = new Date().toLocaleDateString('en-CA', { timeZone })
  return addDays(today, offset)
}

export const addDays = (day: string, n: number) =>
  new Date(Date.parse(`${day}T00:00:00Z`) + n * 86_400_000).toISOString().slice(0, 10)

/** The moment a factory day begins, in milliseconds. */
export const startOfDay = (day: string) => {
  const utc = Date.parse(`${day}T00:00:00Z`)
  const local = new Date(utc).toLocaleString('sv-SE', { timeZone })
  return utc - (Date.parse(`${local.replace(' ', 'T')}Z`) - utc)
}
