import type { ScanResponse } from '../api/gate'
import { formatTime } from './format'
import { formatSeats } from './seats'

/** What the gate screen shows for one scan: a colour, a big word and a few short lines. */
export interface ScanView {
  tone: 'good' | 'bad' | 'warn'
  title: string
  lines: string[]
}

export function describeScan(r: ScanResponse): ScanView {
  const ticket = [
    r.seq && r.quantity ? `Ticket ${r.seq} of ${r.quantity}` : null,
    r.ticketType,
    r.seat ? formatSeats([r.seat]) : null,
  ].filter((s): s is string => !!s)
  switch (r.result) {
    case 'ADMITTED':
      return { tone: 'good', title: 'Welcome in', lines: ticket }
    case 'ALREADY_USED':
      return {
        tone: 'bad',
        title: 'Already used',
        lines: [
          [r.usedAt ? `Scanned in at ${formatTime(r.usedAt)}` : 'Scanned in before', r.gate].filter(Boolean).join(' · '),
          ...(r.usedBy ? [`by ${r.usedBy}`] : []),
          ...ticket,
        ],
      }
    case 'WRONG_EVENT':
      return { tone: 'warn', title: 'Wrong show', lines: ['This ticket is for a different event.', ...ticket] }
    case 'VOID':
      return { tone: 'bad', title: 'Not valid', lines: ['This ticket was cancelled.', ...ticket] }
    default:
      return { tone: 'bad', title: 'Not a ticket', lines: [r.message] }
  }
}

/** The gate remembers which show and gate it's scanning for, so a reload goes straight back to scanning. */
export interface GateSetup {
  eventId: number
  gate: string
}

const SETUP_KEY = 'tixrush.gate'

export function loadSetup(): GateSetup | null {
  try {
    const s = JSON.parse(localStorage.getItem(SETUP_KEY) ?? 'null') as GateSetup | null
    return s && typeof s.eventId === 'number' && typeof s.gate === 'string' && s.gate.trim() ? s : null
  } catch {
    return null
  }
}

export function saveSetup(setup: GateSetup | null) {
  try {
    if (setup) localStorage.setItem(SETUP_KEY, JSON.stringify(setup))
    else localStorage.removeItem(SETUP_KEY)
  } catch {
    // private window / blocked storage: just don't remember
  }
}

/**
 * The camera reads the same QR many times a second while it's in view. Only the first read counts:
 * the same code again within `ms` is ignored (a different code always goes through).
 */
export function createRepeatFilter(ms = 3000, now: () => number = Date.now) {
  let last: { code: string; at: number } | null = null
  return (code: string): boolean => {
    const t = now()
    if (last && last.code === code && t - last.at < ms) return false
    last = { code, at: t }
    return true
  }
}
