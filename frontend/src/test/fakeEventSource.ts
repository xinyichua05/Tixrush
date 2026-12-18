import { act } from '@testing-library/react'

/**
 * A stand-in for the browser's EventSource (jsdom has none). Tests push server messages with emit()
 * and break the connection with fail(). Install it with vi.stubGlobal('EventSource', FakeEventSource).
 */
export class FakeEventSource {
  static readonly CONNECTING = 0
  static readonly OPEN = 1
  static readonly CLOSED = 2
  static instances: FakeEventSource[] = []

  readyState = FakeEventSource.CONNECTING
  onerror: (() => void) | null = null
  closed = false
  private readonly handlers = new Map<string, ((e: MessageEvent<string>) => void)[]>()

  readonly url: string

  constructor(url: string) {
    this.url = url
    FakeEventSource.instances.push(this)
  }

  static latest() {
    return FakeEventSource.instances[FakeEventSource.instances.length - 1]
  }

  addEventListener(name: string, fn: (e: MessageEvent<string>) => void) {
    this.handlers.set(name, [...(this.handlers.get(name) ?? []), fn])
  }

  close() {
    this.closed = true
    this.readyState = FakeEventSource.CLOSED
  }

  /** The server sends one named event. */
  emit(name: string, data: unknown) {
    act(() => {
      if (name === 'hello') this.readyState = FakeEventSource.OPEN
      this.handlers.get(name)?.forEach((fn) => fn(new MessageEvent(name, { data: JSON.stringify(data) })))
    })
  }

  /** The connection breaks: closed=true means the browser gave up (e.g. a 503), false = it will retry. */
  fail(closed: boolean) {
    act(() => {
      this.readyState = closed ? FakeEventSource.CLOSED : FakeEventSource.CONNECTING
      this.onerror?.()
    })
  }
}
