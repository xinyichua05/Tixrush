import { describe, expect, it } from 'vitest'
import type { ScanResponse } from '../api/gate'
import { createRepeatFilter, describeScan } from './gate'

const base: ScanResponse = {
  result: 'ADMITTED', message: 'Welcome in!', seq: 1, quantity: 2, ticketType: 'CAT 1', seat: { row: 'F', number: 12 }, usedAt: null, gate: null, usedBy: null,
}

describe('describeScan', () => {
  it('admitted: green, with which ticket and seat', () => {
    expect(describeScan(base)).toEqual({ tone: 'good', title: 'Welcome in', lines: ['Ticket 1 of 2', 'CAT 1', 'Row F · Seat 12'] })
  })

  it('already used: red, says where and by whom', () => {
    const view = describeScan({ ...base, result: 'ALREADY_USED', usedAt: '2027-01-30T12:05:00Z', gate: 'Gate A', usedBy: 'sam@tixrush.local' })
    expect(view.tone).toBe('bad')
    expect(view.lines[0]).toMatch(/^Scanned in at .+ · Gate A$/)
    expect(view.lines[1]).toBe('by sam@tixrush.local')
  })

  it('not one of ours: red, with the server message', () => {
    const view = describeScan({ ...base, result: 'INVALID', message: 'Not a TixRush ticket.', seq: null, quantity: null, ticketType: null, seat: null })
    expect(view).toEqual({ tone: 'bad', title: 'Not a ticket', lines: ['Not a TixRush ticket.'] })
  })

  it('wrong show: amber', () => {
    expect(describeScan({ ...base, result: 'WRONG_EVENT' }).tone).toBe('warn')
  })
})

describe('createRepeatFilter', () => {
  it('lets a code through once per 3 seconds, but a different code at once', () => {
    let t = 0
    const accept = createRepeatFilter(3000, () => t)
    expect(accept('A')).toBe(true)
    t = 1000
    expect(accept('A')).toBe(false)
    expect(accept('B')).toBe(true)
    expect(accept('A')).toBe(true) // B came in between
    t = 5000
    expect(accept('A')).toBe(true)
  })
})
