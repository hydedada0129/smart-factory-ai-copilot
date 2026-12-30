/* Responsibility: how columns and values of an AI query are shown. Their names and types are only known at run time. */
import type { Cell } from './api/ai'
import { dateTime, shortDate, words } from './format'

const UNITS: [ending: string, unit: string][] = [['_percent', '%'], ['_mm_s', 'mm/s'], ['_c', '°C']]
const DAY = /^\d{4}-\d\d-\d\d$/
const TIME = /^\d{4}-\d\d-\d\dT[\d:.]+Z$/

/** 'yield_percent' -> 'Yield (%)' */
export function columnTitle(name: string): string {
  const unit = UNITS.find(([ending]) => name.endsWith(ending) && name.length > ending.length)
  return unit ? `${words(name.slice(0, -unit[0].length))} (${unit[1]})` : words(name)
}

export function cellText(value: Cell | undefined): string {
  if (value === null || value === undefined) return '–'
  if (typeof value === 'number') return value.toLocaleString('en-US', { maximumFractionDigits: 3 })
  if (typeof value === 'boolean') return value ? 'Yes' : 'No'
  return TIME.test(value) ? dateTime(value) : value
}

/** Short form for chart axes. */
export const axisText = (value: Cell | undefined) =>
  typeof value === 'string' && DAY.test(value) ? shortDate(value) : cellText(value)
