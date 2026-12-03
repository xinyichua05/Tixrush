import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { gateStats, listGateEvents, scanTicket, type ScanResponse } from '../api/gate'
import { testQueryClient } from '../test/setup'
import { GatePage } from './GatePage'

vi.mock('../api/gate', () => ({ listGateEvents: vi.fn(), gateStats: vi.fn(), scanTicket: vi.fn() }))
// No camera in tests: the page falls back to pasting the QR text.
vi.mock('qr-scanner', () => ({
  default: class {
    start() { return Promise.reject(new Error('no camera')) }
    destroy() {}
  },
}))

const scanApi = vi.mocked(scanTicket)
const ticket = { seq: 1, quantity: 2, ticketType: 'CAT 1', seat: null, usedAt: null, gate: null, usedBy: null }

function renderPage() {
  render(<QueryClientProvider client={testQueryClient()}><GatePage /></QueryClientProvider>)
}

describe('GatePage', () => {
  beforeEach(() => {
    localStorage.clear()
    scanApi.mockReset()
    vi.mocked(listGateEvents).mockResolvedValue([{ id: 7, name: 'Neon Monsoon', venue: 'Axiata Arena', startsAt: '2027-01-30T12:00:00Z' }])
    vi.mocked(gateStats).mockResolvedValue({ issued: 120, admitted: 41 })
  })

  it('pick show + gate, then a scan shows a big green or red answer', async () => {
    const user = userEvent.setup()
    renderPage()

    await user.clear(await screen.findByLabelText('Your gate'))
    await user.type(screen.getByLabelText('Your gate'), 'North door')
    await user.click(screen.getByRole('button', { name: /Start scanning/ }))

    expect(await screen.findByText('41')).toBeInTheDocument() // admitted counter
    expect(screen.getByText(/North door/)).toBeInTheDocument()

    scanApi.mockResolvedValueOnce({ result: 'ADMITTED', message: 'Welcome in!', ...ticket } as ScanResponse)
    await user.type(screen.getByLabelText('Ticket QR text'), 'TIX1.7.abc.sig')
    await user.click(screen.getByRole('button', { name: 'Check' }))
    expect(await screen.findByText('Welcome in')).toBeInTheDocument()
    expect(scanApi).toHaveBeenCalledWith('TIX1.7.abc.sig', 7, 'North door')

    scanApi.mockResolvedValueOnce({ result: 'ALREADY_USED', message: 'Already scanned in.', ...ticket, gate: 'Gate B' } as ScanResponse)
    await user.type(screen.getByLabelText('Ticket QR text'), 'TIX1.7.other.sig')
    await user.click(screen.getByRole('button', { name: 'Check' }))
    expect(await screen.findByText('Already used')).toBeInTheDocument()
    expect(screen.getByText(/Gate B/)).toBeInTheDocument()
  })

  it('remembers the setup, so a reload goes straight back to scanning', async () => {
    localStorage.setItem('tixrush.gate', JSON.stringify({ eventId: 7, gate: 'Gate C' }))
    renderPage()
    expect(await screen.findByText('Neon Monsoon')).toBeInTheDocument()
    expect(screen.getByText(/Gate C/)).toBeInTheDocument()
  })
})
