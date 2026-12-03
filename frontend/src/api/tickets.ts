import { saveFile } from '../lib/download'
import { apiBlob, apiFetch } from './client'
import type { TicketResponse } from './types'

/** The e-tickets of one of your orders (signed QR codes). Empty while the order is unpaid. */
export const getTickets = (reservationId: string) =>
  apiFetch<TicketResponse[]>(`/api/orders/${reservationId}/tickets`)

/** Saves the order's tickets as a PDF (one page per person), like the one in the confirmation email. */
export async function downloadTicketsPdf(reservationId: string) {
  const pdf = await apiBlob(`/api/orders/${reservationId}/tickets.pdf`)
  saveFile(pdf, `tixrush-tickets-${reservationId.slice(0, 8)}.pdf`)
}
