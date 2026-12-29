/* Responsibility: shared chart arithmetic: round axis steps, and day marks on a time axis. */
import { addDays, shortDate, startOfDay } from '../../format'

/** Round tick values covering min..max, about four of them. */
export function niceTicks(min: number, max: number): number[] {
  const span = Math.max(max - min, 0.001)
  const raw = span / 4
  const power = 10 ** Math.floor(Math.log10(raw))
  const step = [1, 2, 5, 10].map((m) => m * power).find((s) => s >= raw) ?? raw
  const ticks: number[] = []
  for (let i = Math.floor(min / step); i <= Math.ceil(max / step); i++) ticks.push(Number((i * step).toFixed(6)))
  return ticks
}

export interface TimeWindow {
  start: number
  end: number
}

/** Factory days to a window in milliseconds; the last day counts completely. */
export const timeWindow = (from: string, to: string): TimeWindow => ({ start: startOfDay(from), end: startOfDay(addDays(to, 1)) })

/** Marks at midnight, or every 4 hours when only a day or two is shown. */
export function timeMarks(from: string, to: string, width: number): { at: number; label: string }[] {
  const { start, end } = timeWindow(from, to)
  const days = Math.round((end - start) / 86_400_000)
  if (days <= 2) {
    const step = (days * 24) / 6
    return Array.from({ length: 7 }, (_, i) => {
      const hour = i * step
      return { at: start + hour * 3_600_000, label: hour % 24 === 0 ? shortDate(addDays(from, hour / 24)) : `${String(hour % 24).padStart(2, '0')}:00` }
    })
  }
  const every = Math.max(1, Math.ceil(days / Math.max(2, Math.floor(width / 72))))
  const marks = []
  for (let d = 0; d < days; d += every) {
    const day = addDays(from, d)
    marks.push({ at: startOfDay(day), label: shortDate(day) })
  }
  return marks
}
