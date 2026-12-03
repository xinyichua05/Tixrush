import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactElement } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { downloadTicketsPdf, getTickets } from '../api/tickets'
import type { OrderResponse, TicketResponse } from '../api/types'
import { testQueryClient } from '../test/setup'
import { TicketStub } from './TicketStub'

vi.mock('../api/tickets', () => ({ getTickets: vi.fn(), downloadTicketsPdf: vi.fn() }))
const ticketsApi = vi.mocked(getTickets)

const order: OrderResponse = {
  orderId: 1, reservationId: 'abcd1234-0000-0000-0000-000000000000', eventId: 5, status: 'PAID', strategy: 'queue', expiresAt: null, ticketTypeId: null, quantity: 2, unitPrice: null, seats: [], payWith: 'TEST', refunded: false,
}
const ticket = (seq: number, extra: Partial<TicketResponse> = {}): TicketResponse => ({
  seq, code: `code${seq}aaaaaaaaaaaaaaaaa`, qr: `TIX1.5.code${seq}.sig`, status: 'VALID', seat: null, usedAt: null, gate: null, ...extra,
})

const renderStub = (ui: ReactElement) => render(<QueryClientProvider client={testQueryClient()}>{ui}</QueryClientProvider>)

describe('TicketStub', () => {
  beforeEach(() => ticketsApi.mockReset())

  it('shows a signed QR code per ticket, and flips between them', async () => {
    ticketsApi.mockResolvedValue([ticket(1, { seat: { row: 'F', number: 12 } }), ticket(2, { status: 'USED', usedAt: '2027-01-30T12:05:00Z', gate: 'Gate A' })])
    renderStub(<TicketStub order={order} showQr />)

    expect(await screen.findByText('Scan at the door')).toBeInTheDocument()
    expect(screen.getByText('Ticket 1 of 2')).toBeInTheDocument()
    expect(screen.getByText('Row F · Seat 12')).toBeInTheDocument()
    expect(ticketsApi).toHaveBeenCalledWith(order.reservationId)

    await userEvent.click(screen.getByRole('button', { name: 'Next ticket' }))
    expect(screen.getByText('Ticket 2 of 2')).toBeInTheDocument()
    expect(screen.getByText(/Used · .* · Gate A/)).toBeInTheDocument()
  })

  it('downloads all the tickets as one PDF', async () => {
    ticketsApi.mockResolvedValue([ticket(1), ticket(2)])
    vi.mocked(downloadTicketsPdf).mockResolvedValue()
    renderStub(<TicketStub order={order} showQr />)

    await userEvent.click(await screen.findByRole('button', { name: /Download tickets \(PDF\)/ }))
    expect(downloadTicketsPdf).toHaveBeenCalledWith(order.reservationId)
  })

  it('marks practice tickets and never shows a QR code', () => {
    renderStub(<TicketStub order={order} showQr practice />)
    expect(screen.getByText(/Practice ticket/)).toBeInTheDocument()
    expect(ticketsApi).not.toHaveBeenCalled()
  })
})
