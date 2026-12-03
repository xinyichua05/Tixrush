import { useQuery, useQueryClient } from '@tanstack/react-query'
import { CameraOff, CheckCircle2, CircleAlert, ScanLine, Users, XCircle } from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react'
import { gateStats, listGateEvents, scanTicket, type GateEvent } from '../api/gate'
import { ErrorMessage, Skeleton } from '../components/ui'
import { formatDateTime } from '../lib/format'
import { createRepeatFilter, describeScan, loadSetup, saveSetup, type GateSetup, type ScanView } from '../lib/gate'

/** How long the big green / red answer stays on screen (a new scan replaces it sooner). */
const RESULT_MS = 2500

/**
 * The door. Gate staff pick the show and their gate, then point the phone at tickets:
 * a big green "Welcome in" or a red "Already used · 19:42 · Gate A".
 *
 * The phone only reads the QR; the server decides (signature, right show, first time through).
 * Two phones scanning the same ticket at the same moment: the server lets exactly one in.
 */
export function GatePage() {
  const [setup, setSetup] = useState<GateSetup | null>(loadSetup)
  const events = useQuery({ queryKey: ['gate', 'events'], queryFn: listGateEvents })
  const event = events.data?.find((e) => e.id === setup?.eventId)

  const choose = (s: GateSetup | null) => {
    saveSetup(s)
    setSetup(s)
  }

  if (!setup || (events.data && !event)) {
    return (
      <div className="container narrow page-enter">
        <div className="page-head">
          <div>
            <span className="eyebrow"><ScanLine size={14} /> Gate</span>
            <h1>Gate scanner</h1>
            <p className="muted">Pick the show and your gate, then scan tickets at the door.</p>
          </div>
        </div>
        <ErrorMessage error={events.error} />
        {events.isPending ? <Skeleton height={220} radius={20} /> : <SetupForm events={events.data ?? []} initial={setup} onStart={choose} />}
      </div>
    )
  }

  return <Scanner setup={setup} event={event} onChange={() => choose(null)} />
}

function SetupForm({ events, initial, onStart }: { events: GateEvent[]; initial: GateSetup | null; onStart: (s: GateSetup) => void }) {
  const [eventId, setEventId] = useState<number | ''>(initial?.eventId ?? events[0]?.id ?? '')
  const [gate, setGate] = useState(initial?.gate ?? 'Gate A')

  if (events.length === 0) return <p className="muted">No upcoming shows to scan for.</p>

  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (eventId !== '' && gate.trim()) onStart({ eventId, gate: gate.trim() })
  }
  return (
    <form className="panel glass gate-setup" onSubmit={submit}>
      <label className="field">
        <span>Show</span>
        <select className="select" value={eventId} onChange={(e) => setEventId(Number(e.target.value))} required>
          {events.map((ev) => (
            <option key={ev.id} value={ev.id}>{ev.name} · {formatDateTime(ev.startsAt)}</option>
          ))}
        </select>
      </label>
      <label className="field">
        <span>Your gate</span>
        <input value={gate} onChange={(e) => setGate(e.target.value)} maxLength={40} placeholder="Gate A" required />
      </label>
      <button type="submit" className="btn btn-primary btn-lg btn-block">
        <ScanLine size={18} /> Start scanning
      </button>
    </form>
  )
}

function Scanner({ setup, event, onChange }: { setup: GateSetup; event?: GateEvent; onChange: () => void }) {
  const queryClient = useQueryClient()
  const stats = useQuery({ queryKey: ['gate', 'stats', setup.eventId], queryFn: () => gateStats(setup.eventId), refetchInterval: 5000 })
  const [view, setView] = useState<ScanView | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const [manual, setManual] = useState('')
  const accept = useMemo(() => createRepeatFilter(3000), [])
  const busyRef = useRef(false)
  const hideTimer = useRef(0)

  const check = useCallback(async (payload: string) => {
    if (busyRef.current || !accept(payload)) return
    busyRef.current = true
    setBusy(true)
    setError(null)
    try {
      const r = await scanTicket(payload, setup.eventId, setup.gate)
      const v = describeScan(r)
      setView(v)
      navigator.vibrate?.(v.tone === 'good' ? 80 : [200, 100, 200])
      window.clearTimeout(hideTimer.current)
      hideTimer.current = window.setTimeout(() => setView(null), RESULT_MS)
      void queryClient.invalidateQueries({ queryKey: ['gate', 'stats', setup.eventId] })
    } catch (e) {
      setError(e)
    } finally {
      busyRef.current = false
      setBusy(false)
    }
  }, [accept, queryClient, setup.eventId, setup.gate])

  useEffect(() => () => window.clearTimeout(hideTimer.current), [])

  const submitManual = (e: FormEvent) => {
    e.preventDefault()
    if (manual.trim()) void check(manual.trim()).then(() => setManual(''))
  }

  return (
    <div className="container narrow page-enter gate">
      <div className="gate-bar glass">
        <div>
          <strong>{event?.name ?? 'Loading…'}</strong>
          <span className="muted small">{setup.gate}{event ? ` · ${event.venue}` : ''}</span>
        </div>
        <div className="gate-count" title="Admitted / tickets issued">
          <Users size={16} />
          <strong>{stats.data ? stats.data.admitted.toLocaleString() : '–'}</strong>
          <span className="muted">/ {stats.data ? stats.data.issued.toLocaleString() : '–'}</span>
        </div>
        <button type="button" className="btn btn-ghost btn-sm" onClick={onChange}>Change</button>
      </div>

      <div className="gate-camera">
        <Camera onCode={check} />
        {view && (
          <button type="button" className={`gate-result gate-${view.tone}`} onClick={() => setView(null)} aria-live="assertive">
            {view.tone === 'good' ? <CheckCircle2 size={72} /> : view.tone === 'warn' ? <CircleAlert size={72} /> : <XCircle size={72} />}
            <strong>{view.title}</strong>
            {view.lines.map((l) => <span key={l}>{l}</span>)}
          </button>
        )}
      </div>

      <ErrorMessage error={error} />

      <form className="gate-manual" onSubmit={submitManual}>
        <input value={manual} onChange={(e) => setManual(e.target.value)} placeholder="Or paste the ticket's QR text" aria-label="Ticket QR text" />
        <button type="submit" className="btn btn-glass" disabled={busy || !manual.trim()}>Check</button>
      </form>
    </div>
  )
}

/**
 * The phone camera, reading QR codes with the qr-scanner library (loaded only on this page).
 * Browsers only give camera access on https:// or localhost.
 */
function Camera({ onCode }: { onCode: (code: string) => void }) {
  const video = useRef<HTMLVideoElement>(null)
  const onCodeRef = useRef(onCode)
  const [state, setState] = useState<'starting' | 'on' | 'off'>('starting')

  useEffect(() => {
    onCodeRef.current = onCode
  }, [onCode])

  useEffect(() => {
    let cancelled = false
    let scanner: { destroy: () => void } | null = null
    import('qr-scanner')
      .then(async ({ default: QrScanner }) => {
        if (cancelled || !video.current) return
        const s = new QrScanner(video.current, (r) => onCodeRef.current(r.data), {
          preferredCamera: 'environment',
          highlightScanRegion: true,
          highlightCodeOutline: true,
          maxScansPerSecond: 8,
        })
        scanner = s
        await s.start()
        if (!cancelled) setState('on')
      })
      .catch(() => {
        if (!cancelled) setState('off')
      })
    return () => {
      cancelled = true
      scanner?.destroy()
    }
  }, [])

  return (
    <div className="camera-box">
      <video ref={video} muted playsInline />
      {state === 'starting' && <span className="camera-note">Starting the camera…</span>}
      {state === 'off' && (
        <span className="camera-note">
          <CameraOff size={28} /> No camera. Allow camera access (https or localhost only), or paste the QR text below.
        </span>
      )}
    </div>
  )
}
