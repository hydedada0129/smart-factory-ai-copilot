/* Responsibility: typed calls for questions in plain language and their history. */
import { getJson, post, type Page } from './http'

export type Cell = string | number | boolean | null

export interface QueryResult {
  columns: string[]
  rows: Cell[][]
  truncated: boolean
}

/** `label` and `value` are positions in the result's columns. */
export interface AnswerChart {
  type: 'BAR' | 'LINE'
  label: number
  value: number
}

export type AiAnswer =
  | { id: number; status: 'ANSWERED'; title: string; sql: string; chart: AnswerChart | null; result: QueryResult }
  | { id: number; status: 'CANNOT_ANSWER'; message: string }

export interface AskedQuestion {
  id: number
  askedAt: string
  askedBy: string
  question: string
  outcome: 'ANSWERED' | 'NOT_ANSWERABLE' | 'REFUSED' | 'FAILED'
  sql: string | null
  rowCount: number | null
  durationMs: number
}

export const askQuestion = (question: string) => post<AiAnswer>('/api/ai/query', { question })
export const fetchQuestions = (page: number) => getJson<Page<AskedQuestion>>('/api/ai/queries', { page, size: 10 })
