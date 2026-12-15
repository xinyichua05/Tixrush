import { useQueryClient, type QueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useSyncExternalStore } from 'react'
import type { EventResponse } from '../api/types'

/**
 * Live updates for one event, pushed by the server (Server-Sent Events): taken seats and "N left"
 * change on screen the moment anyone buys, without asking the server again and again.
 *
 * One connection per event, shared by every component that calls this (the event page and its seat
 * map both do). The messages update React Query's cache directly, so the components just re-render.
 *
 * Polling stays as a safety net: slow (30 s) while live, today's fast interval when the stream is
 * down (server restarting, a proxy that blocks streams, too many viewers on one server, tests).
 *
 *   status  'live' (connected) | 'connecting' | 'offline'
 *   copy    which server copy we're connected to, e.g. "app-2" (shown in the Live pill's tooltip)
 */
export type LiveStatus = 'connecting' | 'live' | 'offline'

export interface LiveState {
  status: LiveStatus
  copy: string | null
}

/** How often to poll as a safety net while the stream is up. */
export const LIVE_SAFETY_POLL_MS = 30_000
/** After the server refused or the stream died for good, try a new stream this much later. */
const RETRY_MS = 30_000
const OFFLINE: LiveState = { status: 'offline', copy: null }

interface Connection {
  source: EventSource | null
  users: number
  state: LiveState
  retry: ReturnType<typeof setTimeout> | null
}

const connections = new Map<number, Connection>()
/** Components to re-render when an event's state changes (kept apart, so the order of hooks doesn't matter). */
const listeners = new Map<number, Set<() => void>>()

/** Poll every `fastMs` unless the stream is live, then only every 30 s. */
export function pollInterval(status: LiveStatus, fastMs: number) {
  return status === 'live' ? LIVE_SAFETY_POLL_MS : fastMs
}

export function useLiveEvent(eventId: number): LiveState {
  const queryClient = useQueryClient()

  useEffect(() => {
    if (!Number.isFinite(eventId)) return
    acquire(eventId, queryClient)
    return () => release(eventId)
  }, [eventId, queryClient])

  const subscribe = useCallback((onChange: () => void) => {
    const set = listeners.get(eventId) ?? new Set()
    listeners.set(eventId, set)
    set.add(onChange)
    return () => {
      set.delete(onChange)
      if (!set.size) listeners.delete(eventId)
    }
  }, [eventId])
  return useSyncExternalStore(subscribe, () => connections.get(eventId)?.state ?? OFFLINE)
}

// ---- the shared connections ----

function acquire(eventId: number, queryClient: QueryClient) {
  let c = connections.get(eventId)
  if (!c) {
    c = { source: null, users: 0, state: OFFLINE, retry: null }
    connections.set(eventId, c)
    open(eventId, c, queryClient)
  }
  c.users++
}

function release(eventId: number) {
  const c = connections.get(eventId)
  if (!c || --c.users > 0) return
  c.source?.close()
  if (c.retry) clearTimeout(c.retry)
  connections.delete(eventId)
  listeners.get(eventId)?.forEach((l) => l())
}

function setState(eventId: number, c: Connection, state: LiveState) {
  c.state = state
  listeners.get(eventId)?.forEach((l) => l())
}

function open(eventId: number, c: Connection, queryClient: QueryClient) {
  if (typeof EventSource === 'undefined') return // very old browser (or a test): polling only
  const source = new EventSource(`/api/events/${eventId}/live`)
  c.source = source
  setState(eventId, c, { status: 'connecting', copy: null })

  const refresh = () => {
    // Anything could have changed while we weren't connected: fetch a fresh picture once.
    queryClient.invalidateQueries({ queryKey: ['seats-taken', eventId] })
    queryClient.invalidateQueries({ queryKey: ['event', eventId] })
  }

  source.addEventListener('hello', (e) => {
    const { copy } = JSON.parse((e as MessageEvent<string>).data) as { copy: string }
    setState(eventId, c, { status: 'live', copy })
    refresh()
  })

  source.addEventListener('seats', (e) => {
    const m = JSON.parse((e as MessageEvent<string>).data) as { typeId: number; taken: number[]; freed: number[]; full: boolean }
    const key = ['seats-taken', eventId, m.typeId]
    if (queryClient.isFetching({ queryKey: key, exact: true })) {
      // A fresh picture is on its way, but it may be OLDER than this change and would overwrite it.
      // Ask once more afterwards: that answer is certainly newer.
      void queryClient.cancelQueries({ queryKey: key, exact: true }).then(() =>
        queryClient.invalidateQueries({ queryKey: key, exact: true }))
      return
    }
    queryClient.setQueryData<number[]>(key, (old) => {
      if (m.full) return m.taken
      if (!old) return old // no seat map of this zone is open
      const next = new Set(old)
      m.taken.forEach((id) => next.add(id))
      m.freed.forEach((id) => next.delete(id))
      return [...next]
    })
  })

  source.addEventListener('stock', (e) => {
    const { left } = JSON.parse((e as MessageEvent<string>).data) as { left: Record<string, number> }
    queryClient.setQueryData<EventResponse>(['event', eventId], (old) => (old ? withStock(old, left) : old))
  })

  source.addEventListener('reset', refresh)

  source.onerror = () => {
    if (source.readyState === EventSource.CLOSED) {
      // Refused (e.g. 503: that server copy has too many viewers). Poll for now, try again later.
      source.close()
      setState(eventId, c, OFFLINE)
      c.retry = setTimeout(() => {
        c.retry = null
        if (connections.get(eventId) === c) open(eventId, c, queryClient)
      }, RETRY_MS)
    } else {
      setState(eventId, c, { status: 'connecting', copy: null }) // the browser reconnects by itself
    }
  }
}

/** The event with new "tickets left" numbers. "event" = the old single pool (no ticket types). */
export function withStock(event: EventResponse, left: Record<string, number>): EventResponse {
  if (!event.ticketTypes.length) {
    return left.event === undefined ? event : { ...event, availableTickets: left.event }
  }
  const ticketTypes = event.ticketTypes.map((t) =>
    left[t.id] === undefined ? t : { ...t, availableTickets: left[t.id] })
  return { ...event, ticketTypes, availableTickets: ticketTypes.reduce((n, t) => n + t.availableTickets, 0) }
}
