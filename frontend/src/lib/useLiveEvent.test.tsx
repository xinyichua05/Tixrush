import { QueryClientProvider, type QueryClient } from '@tanstack/react-query'
import { act, renderHook } from '@testing-library/react'
import type { ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { EventResponse, TicketType } from '../api/types'
import { FakeEventSource } from '../test/fakeEventSource'
import { testQueryClient } from '../test/setup'
import { pollInterval, useLiveEvent, withStock } from './useLiveEvent'

const type = (id: number, availableTickets: number) => ({ id, availableTickets }) as TicketType
const event = (types: TicketType[], availableTickets = 0) =>
  ({ id: 7, availableTickets, ticketTypes: types }) as unknown as EventResponse

describe('useLiveEvent', () => {
  let client: QueryClient
  const wrapper = ({ children }: { children: ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>

  beforeEach(() => {
    client = testQueryClient()
    FakeEventSource.instances = []
    vi.stubGlobal('EventSource', FakeEventSource)
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('goes live on hello, then applies seat changes and "N left" straight into the cache', () => {
    client.setQueryData(['seats-taken', 7, 2], [3, 4])
    client.setQueryData(['event', 7], event([type(2, 10), type(5, 40)], 50))
    const { result } = renderHook(() => useLiveEvent(7), { wrapper })
    const server = FakeEventSource.latest()
    expect(server.url).toBe('/api/events/7/live')
    expect(result.current.status).toBe('connecting')

    server.emit('hello', { copy: 'app-2' })
    expect(result.current).toEqual({ status: 'live', copy: 'app-2' })

    server.emit('seats', { typeId: 2, taken: [5, 6], freed: [3], full: false })
    expect(new Set(client.getQueryData<number[]>(['seats-taken', 7, 2]))).toEqual(new Set([4, 5, 6]))

    server.emit('seats', { typeId: 2, taken: [9], freed: [], full: true }) // a whole new list
    expect(client.getQueryData(['seats-taken', 7, 2])).toEqual([9])

    server.emit('stock', { left: { 2: 7 } })
    const e = client.getQueryData<EventResponse>(['event', 7])!
    expect(e.ticketTypes.map((t) => t.availableTickets)).toEqual([7, 40])
    expect(e.availableTickets).toBe(47)
  })

  it('a change that arrives while a fresh list is loading: that (maybe older) answer is dropped and asked again', async () => {
    // A seat list that is still loading. The hook cancels it, so this promise fails with CancelledError:
    // catch that here (a seat map's useQuery does it in the real app).
    client.fetchQuery({ queryKey: ['seats-taken', 7, 2], queryFn: () => new Promise<number[]>(() => {}) }).catch(() => {})
    const again = vi.spyOn(client, 'invalidateQueries')
    renderHook(() => useLiveEvent(7), { wrapper })
    FakeEventSource.latest().emit('seats', { typeId: 2, taken: [5], freed: [], full: false })
    await vi.waitFor(() => expect(again).toHaveBeenCalledWith({ queryKey: ['seats-taken', 7, 2], exact: true }))
  })

  it('a zone whose seat map is not open is left alone', () => {
    renderHook(() => useLiveEvent(7), { wrapper })
    FakeEventSource.latest().emit('seats', { typeId: 3, taken: [1], freed: [], full: false })
    expect(client.getQueryData(['seats-taken', 7, 3])).toBeUndefined()
  })

  it('on (re)connect and reset, fetches a fresh picture: changes may have been missed', () => {
    const refetch = vi.spyOn(client, 'invalidateQueries')
    renderHook(() => useLiveEvent(7), { wrapper })
    FakeEventSource.latest().emit('hello', { copy: 'local' })
    expect(refetch).toHaveBeenCalledWith({ queryKey: ['seats-taken', 7] })
    expect(refetch).toHaveBeenCalledWith({ queryKey: ['event', 7] })
    refetch.mockClear()
    FakeEventSource.latest().emit('reset', {})
    expect(refetch).toHaveBeenCalledTimes(2)
  })

  it('the event page and its seat map share ONE connection, closed when both are gone', () => {
    const a = renderHook(() => useLiveEvent(7), { wrapper })
    const b = renderHook(() => useLiveEvent(7), { wrapper })
    expect(FakeEventSource.instances).toHaveLength(1)
    a.unmount()
    expect(FakeEventSource.latest().closed).toBe(false)
    b.unmount()
    expect(FakeEventSource.latest().closed).toBe(true)
  })

  it('refused (e.g. too many viewers): offline, polls fast, and tries a new stream 30 s later', () => {
    vi.useFakeTimers()
    const { result } = renderHook(() => useLiveEvent(7), { wrapper })
    FakeEventSource.latest().fail(true)
    expect(result.current.status).toBe('offline')
    expect(pollInterval(result.current.status, 4000)).toBe(4000)

    act(() => vi.advanceTimersByTime(30_000))
    expect(FakeEventSource.instances).toHaveLength(2)
    FakeEventSource.latest().emit('hello', { copy: 'app-1' })
    expect(result.current.status).toBe('live')
    expect(pollInterval(result.current.status, 4000)).toBe(30_000)
  })

  it('a dropped line shows "connecting" while the browser reconnects by itself', () => {
    const { result } = renderHook(() => useLiveEvent(7), { wrapper })
    FakeEventSource.latest().emit('hello', { copy: 'app-1' })
    FakeEventSource.latest().fail(false)
    expect(result.current.status).toBe('connecting')
    expect(FakeEventSource.instances).toHaveLength(1)
  })

  it('without EventSource at all: just offline (polling)', () => {
    vi.unstubAllGlobals()
    vi.stubGlobal('EventSource', undefined)
    const { result } = renderHook(() => useLiveEvent(7), { wrapper })
    expect(result.current.status).toBe('offline')
  })
})

describe('withStock', () => {
  it('an old single-pool event uses "event"', () => {
    expect(withStock(event([], 20), { event: 19 }).availableTickets).toBe(19)
    expect(withStock(event([], 20), { 4: 1 }).availableTickets).toBe(20)
  })
})
