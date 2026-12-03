import { useQuery } from '@tanstack/react-query'
import { ChevronLeft, ChevronRight, Download } from 'lucide-react'
import { QRCodeSVG } from 'qrcode.react'
import { useState } from 'react'
import { toast } from 'sonner'
import { ApiError } from '../api/client'
import { downloadTicketsPdf, getTickets } from '../api/tickets'
import { formatTime } from '../lib/format'
import { formatSeats } from '../lib/seats'
import { Skeleton } from './ui'

/**
 * The real e-tickets of a paid order: one signed QR code per person (TIX1.<event>.<code>.<signature>),
 * with arrows to flip through them when the order has several. A ticket already scanned in at the
 * gate is greyed out and says when and where. "PDF" saves them all to print or keep offline.
 */
export function TicketQr({ reservationId }: { reservationId: string }) {
  const tickets = useQuery({ queryKey: ['tickets', reservationId], queryFn: () => getTickets(reservationId) })
  const [index, setIndex] = useState(0)

  if (tickets.isPending) return <Skeleton height={176} width={176} radius={12} />
  if (tickets.isError) return <span className="qr-caption">Couldn't load your tickets</span>
  const list = tickets.data
  if (list.length === 0) return <span className="qr-caption">Tickets appear once paid</span>

  const current = Math.min(index, list.length - 1)
  const t = list[current]
  const used = t.status !== 'VALID'
  return (
    <>
      <div className={`qr-box${used ? ' is-used' : ''}`}>
        <QRCodeSVG value={t.qr} size={160} level="M" title={`Ticket ${t.seq} QR code`} />
      </div>
      {list.length > 1 && (
        <div className="qr-pager">
          <button type="button" className="icon-btn" onClick={() => setIndex(current - 1)} disabled={current === 0} aria-label="Previous ticket">
            <ChevronLeft size={16} />
          </button>
          <span>Ticket {current + 1} of {list.length}</span>
          <button type="button" className="icon-btn" onClick={() => setIndex(current + 1)} disabled={current === list.length - 1} aria-label="Next ticket">
            <ChevronRight size={16} />
          </button>
        </div>
      )}
      {t.seat && <span className="qr-seat">{formatSeats([t.seat])}</span>}
      <span className="qr-caption">
        {t.status === 'USED'
          ? `Used${t.usedAt ? ` · ${formatTime(t.usedAt)}` : ''}${t.gate ? ` · ${t.gate}` : ''}`
          : t.status === 'VOID' ? 'Not valid' : 'Scan at the door'}
      </span>
      <span className="qr-code mono">{t.code.slice(0, 8).toUpperCase()}</span>
      <PdfButton reservationId={reservationId} count={list.length} />
    </>
  )
}

function PdfButton({ reservationId, count }: { reservationId: string; count: number }) {
  const [busy, setBusy] = useState(false)
  async function download() {
    setBusy(true)
    try {
      await downloadTicketsPdf(reservationId)
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Couldn't download your tickets. Please try again.")
    } finally {
      setBusy(false)
    }
  }
  return (
    <button type="button" className="btn btn-ghost btn-sm qr-pdf" onClick={download} disabled={busy}>
      <Download size={14} /> {busy ? 'Preparing…' : count > 1 ? 'Download tickets (PDF)' : 'Download ticket (PDF)'}
    </button>
  )
}
