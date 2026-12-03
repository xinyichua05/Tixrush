import { apiFetch } from './client'
import type { TicketResponse } from './types'

/** The e-tickets of one of your orders (signed QR codes). Empty while the order is unpaid. */
export const getTickets = (reservationId: string) =>
  apiFetch<TicketResponse[]>(`/api/orders/${reservationId}/tickets`)
