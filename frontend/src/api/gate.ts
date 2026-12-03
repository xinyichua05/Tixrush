import { apiFetch } from './client'
import type { SeatLabel } from './types'

/** com.tixrush.gate.GateService.Result */
export type ScanResult = 'ADMITTED' | 'ALREADY_USED' | 'WRONG_EVENT' | 'VOID' | 'INVALID'

/** com.tixrush.gate.GateService.ScanResponse: what the gate screen shows. Ticket fields are null for INVALID. */
export interface ScanResponse {
  result: ScanResult
  message: string
  seq: number | null
  quantity: number | null
  ticketType: string | null
  seat: SeatLabel | null
  usedAt: string | null // ALREADY_USED: when it was first scanned in
  gate: string | null // ...at which gate
  usedBy: string | null // ...by which staff member
}

export interface GateEvent {
  id: number
  name: string
  venue: string
  startsAt: string
}

export interface GateStats {
  issued: number
  admitted: number
}

export interface StaffMember {
  id: number
  email: string
}

// Gate staff + admins
export const listGateEvents = () => apiFetch<GateEvent[]>('/api/gate/events')
export const gateStats = (eventId: number) => apiFetch<GateStats>(`/api/gate/events/${eventId}/stats`)
export const scanTicket = (payload: string, eventId: number, gate: string) =>
  apiFetch<ScanResponse>('/api/gate/scan', { method: 'POST', body: { payload, eventId, gate } })

// Admins: who may scan
export const listStaff = () => apiFetch<StaffMember[]>('/api/admin/staff')
export const addStaff = (email: string) => apiFetch<StaffMember>('/api/admin/staff', { method: 'POST', body: { email } })
export const removeStaff = (userId: number) => apiFetch<void>(`/api/admin/staff/${userId}`, { method: 'DELETE' })
