/* Responsibility: login, logout and "who am I". */
import { getJson, post } from './http'

export type Role = 'ADMIN' | 'ENGINEER' | 'VIEWER'

export interface User {
  username: string
  displayName: string
  role: Role
  timeZone: string
}

export const fetchMe = () => getJson<User>('/api/auth/me')
export const login = (username: string, password: string) => post<User>('/api/auth/login', { username, password })
export const logout = () => post<void>('/api/auth/logout')
