import { ArrowRight } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { toast } from 'sonner'
import { resetPassword } from '../api/auth'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/useAuth'
import { AuthShell, PasswordInput } from '../components/AuthForm'

/** Opened from the "reset your password" email: /reset-password?token=… */
export function ResetPasswordPage() {
  const [params] = useSearchParams()
  const token = params.get('token') ?? ''
  const { logIn } = useAuth()
  const navigate = useNavigate()

  const [password, setPassword] = useState('')
  const [repeat, setRepeat] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const [mismatch, setMismatch] = useState(false)

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setMismatch(password !== repeat)
    if (password !== repeat) return
    setBusy(true)
    setError(null)
    try {
      logIn((await resetPassword(token, password)).token)
      toast.success('Password changed. You are logged in.')
      navigate('/', { replace: true })
    } catch (err) {
      setError(err instanceof ApiError ? err : new ApiError(0, String(err)))
      setBusy(false)
    }
  }

  if (!token) {
    return (
      <AuthShell welcomeBack>
        <div className="auth-form">
          <h1>This link is incomplete</h1>
          <p className="muted">Open the link from the email again, or ask for a new one.</p>
          <Link to="/forgot-password" className="btn btn-primary btn-lg btn-block">Send me a new link</Link>
        </div>
      </AuthShell>
    )
  }

  // 400 without field errors = the link itself is bad (used, expired or made up).
  const linkIsBad = error?.status === 400 && Object.keys(error.fieldErrors).length === 0
  return (
    <AuthShell welcomeBack>
      <form className="auth-form" onSubmit={handleSubmit} noValidate>
        <h1>Choose a new password</h1>
        <p className="muted">At least 8 characters. You'll be logged in straight away.</p>

        <label className="field">
          <span>New password</span>
          <PasswordInput value={password} onChange={setPassword} isNew placeholder="At least 8 characters" />
          {error?.fieldErrors.password && <small className="field-error">{error.fieldErrors.password}</small>}
        </label>
        <label className="field">
          <span>Repeat it</span>
          <PasswordInput value={repeat} onChange={setRepeat} isNew placeholder="The same again" />
          {mismatch && <small className="field-error">The two passwords don't match.</small>}
        </label>

        {error && Object.keys(error.fieldErrors).length === 0 && (
          <div className="alert alert-error" role="alert">
            {error.message}
            {linkIsBad && <> <Link to="/forgot-password">Get a new link</Link></>}
          </div>
        )}

        <button type="submit" className="btn btn-primary btn-lg btn-block" disabled={busy}>
          {busy ? 'Saving…' : 'Save new password'} {!busy && <ArrowRight size={18} />}
        </button>
      </form>
    </AuthShell>
  )
}
