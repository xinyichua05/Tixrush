import { ArrowRight, Mail, MailCheck } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { Link, useLocation } from 'react-router'
import { forgotPassword } from '../api/auth'
import { ApiError } from '../api/client'
import { AuthShell } from '../components/AuthForm'

/**
 * "Forgot password?": we email a one-time link. The answer is the same whether or not the
 * email has an account, so this page can't be used to find out who uses TixRush.
 */
export function ForgotPasswordPage() {
  const typed = (useLocation().state as { email?: string } | null)?.email ?? ''
  const [email, setEmail] = useState(typed)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const [sentTo, setSentTo] = useState<string | null>(null)

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      await forgotPassword(email)
      setSentTo(email.trim())
    } catch (err) {
      setError(err instanceof ApiError ? err : new ApiError(0, String(err)))
    } finally {
      setBusy(false)
    }
  }

  return (
    <AuthShell welcomeBack>
      {sentTo ? (
        <div className="auth-form">
          <span className="auth-icon"><MailCheck size={26} /></span>
          <h1>Check your email</h1>
          <p className="muted">
            If <strong className="ink">{sentTo}</strong> has a TixRush account, a link to choose a new password is on
            its way. It works once, for 30 minutes.
          </p>
          <p className="muted small">Nothing after a few minutes? Check your spam folder, or try again.</p>
          <button type="button" className="btn btn-ghost btn-block" onClick={() => setSentTo(null)}>Try another email</button>
          <p className="muted center small"><Link to="/login">Back to log in</Link></p>
        </div>
      ) : (
        <form className="auth-form" onSubmit={handleSubmit} noValidate>
          <h1>Forgot your password?</h1>
          <p className="muted">Enter your email and we'll send you a link to choose a new one.</p>

          <label className="field">
            <span>Email</span>
            <div className="input-icon">
              <Mail size={18} />
              <input type="email" autoComplete="email" placeholder="you@example.com" value={email} onChange={(e) => setEmail(e.target.value)} required />
            </div>
            {error?.fieldErrors.email && <small className="field-error">{error.fieldErrors.email}</small>}
          </label>

          {error && Object.keys(error.fieldErrors).length === 0 && (
            <div className="alert alert-error" role="alert">{error.message}</div>
          )}

          <button type="submit" className="btn btn-primary btn-lg btn-block" disabled={busy}>
            {busy ? 'Please wait…' : 'Email me a link'} {!busy && <ArrowRight size={18} />}
          </button>
          <p className="muted center small">Remembered it? <Link to="/login">Log in</Link></p>
        </form>
      )}
    </AuthShell>
  )
}
