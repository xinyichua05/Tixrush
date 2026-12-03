import { ArrowRight, MailCheck } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { toast } from 'sonner'
import { resendSignup, verifySignup } from '../api/auth'
import { ApiError } from '../api/client'
import { useNow } from '../lib/useNow'

/**
 * Sign-up step 2: "Enter the 6-digit code we sent to you@example.com".
 * "Send a new code" unlocks after a minute (the server enforces the same).
 */
export function VerifyCodeStep({ email, resendAt: firstResendAt, onVerified, onChangeEmail }: {
  email: string
  /** Epoch ms when "send a new code" unlocks. */
  resendAt: number
  onVerified: (token: string) => void
  onChangeEmail: () => void
}) {
  const now = useNow()
  const [code, setCode] = useState('')
  const [resendAt, setResendAt] = useState(firstResendAt)
  const [busy, setBusy] = useState(false)
  const [sending, setSending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const waitSeconds = Math.max(0, Math.ceil((resendAt - now) / 1000))

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (code.length !== 6) {
      setError('The code has 6 digits.')
      return
    }
    setBusy(true)
    setError(null)
    try {
      onVerified((await verifySignup(email, code)).token)
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err))
      setBusy(false)
    }
  }

  async function handleResend() {
    setSending(true)
    setError(null)
    try {
      const res = await resendSignup(email)
      setResendAt(Date.now() + res.resendAfterSeconds * 1000)
      setCode('')
      toast.success('New code sent. Check your inbox.')
    } catch (err) {
      if (err instanceof ApiError && err.status === 429 && err.retryAfterSeconds) {
        setResendAt(Date.now() + err.retryAfterSeconds * 1000)
      } else {
        setError(err instanceof ApiError ? err.message : String(err))
      }
    } finally {
      setSending(false)
    }
  }

  return (
    <form className="auth-form" onSubmit={handleSubmit} noValidate>
      <span className="auth-icon"><MailCheck size={26} /></span>
      <h1>Check your email</h1>
      <p className="muted">
        We sent a 6-digit code to <strong className="ink">{email}</strong>. Enter it below to create your account.
        It works for 15 minutes.
      </p>

      <label className="field">
        <span>Code</span>
        <input
          className="code-input"
          inputMode="numeric"
          autoComplete="one-time-code"
          placeholder="••••••"
          maxLength={6}
          value={code}
          onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
          autoFocus
          required
        />
      </label>

      {error && <div className="alert alert-error" role="alert">{error}</div>}

      <button type="submit" className="btn btn-primary btn-lg btn-block" disabled={busy}>
        {busy ? 'Checking…' : 'Confirm and create account'} {!busy && <ArrowRight size={18} />}
      </button>

      <p className="muted center small">
        No email? Check your spam folder, or{' '}
        {waitSeconds > 0 ? (
          <span>send a new code in {waitSeconds}s</span>
        ) : (
          <button type="button" className="text-btn" onClick={handleResend} disabled={sending}>
            {sending ? 'sending…' : 'send a new code'}
          </button>
        )}
        .
      </p>
      <p className="muted center small">
        Wrong email? <button type="button" className="text-btn" onClick={onChangeEmail}>Change it</button>
      </p>
    </form>
  )
}
