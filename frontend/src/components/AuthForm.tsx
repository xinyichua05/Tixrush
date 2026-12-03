import { ArrowRight, Eye, EyeOff, Lock, Mail, ShieldCheck, Ticket, Zap } from 'lucide-react'
import { useState, type FormEvent, type ReactNode } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { toast } from 'sonner'
import { login, needsCode, register } from '../api/auth'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/useAuth'
import { EventPoster } from './EventPoster'
import { VerifyCodeStep } from './VerifyCodeStep'

/** The two-panel card (picture + form) used by every sign-in page. */
export function AuthShell({ welcomeBack, children }: { welcomeBack: boolean; children: ReactNode }) {
  return (
    <div className="container">
      <div className="auth">
        <EventPoster event={{ id: welcomeBack ? 7 : 11, name: welcomeBack ? 'Welcome back' : 'Join the rush' }} className="auth-art" showInitials={false}>
          <div className="auth-art-content">
            <span className="eyebrow"><Ticket size={14} /> TixRush</span>
            <h2>{welcomeBack ? 'Your next night out is waiting.' : 'Never miss the drop again.'}</h2>
            <ul>
              <li><Zap size={16} /> Instant seat reservation, even in a rush</li>
              <li><ShieldCheck size={16} /> Safe, simple checkout</li>
              <li><Ticket size={16} /> QR tickets in your pocket</li>
            </ul>
          </div>
        </EventPoster>
        {children}
      </div>
    </div>
  )
}

/** Password input with a show/hide eye. */
export function PasswordInput({ value, onChange, isNew, placeholder }: {
  value: string
  onChange: (v: string) => void
  isNew: boolean
  placeholder: string
}) {
  const [show, setShow] = useState(false)
  return (
    <div className="input-icon">
      <Lock size={18} />
      <input
        type={show ? 'text' : 'password'}
        autoComplete={isNew ? 'new-password' : 'current-password'}
        placeholder={placeholder}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        required
      />
      <button type="button" className="input-action" onClick={() => setShow((s) => !s)} aria-label={show ? 'Hide password' : 'Show password'}>
        {show ? <EyeOff size={18} /> : <Eye size={18} />}
      </button>
    </div>
  )
}

/**
 * Shared by /login and /register. After success, returns to the page that sent you here.
 * Signing up has two steps: email + password, then the 6-digit code we email (the account only
 * exists once the code comes back, so every account has a real, reachable email).
 */
export function AuthForm({ mode }: { mode: 'login' | 'register' }) {
  const { logIn } = useAuth()
  const navigate = useNavigate()
  const from = (useLocation().state as { from?: string } | null)?.from ?? '/'

  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  /** Step 2 of signing up: where the code went, and when "send again" unlocks. */
  const [codeSent, setCodeSent] = useState<{ email: string; resendAt: number } | null>(null)

  function finish(token: string, message: string) {
    logIn(token)
    toast.success(message)
    navigate(from, { replace: true })
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault() // stop the browser's own full-page form submit
    setBusy(true)
    setError(null)
    try {
      if (mode === 'login') {
        finish((await login(email, password)).token, 'Welcome back!')
        return
      }
      const res = await register(email, password)
      if (needsCode(res)) {
        setCodeSent({ email: res.email, resendAt: Date.now() + res.resendAfterSeconds * 1000 })
      } else {
        finish(res.token, 'Account created. Welcome to TixRush!')
      }
    } catch (err) {
      setError(err instanceof ApiError ? err : new ApiError(0, String(err)))
    } finally {
      setBusy(false)
    }
  }

  const isLogin = mode === 'login'

  if (codeSent) {
    return (
      <AuthShell welcomeBack={false}>
        <VerifyCodeStep
          email={codeSent.email}
          resendAt={codeSent.resendAt}
          onVerified={(token) => finish(token, 'Email confirmed. Welcome to TixRush!')}
          onChangeEmail={() => setCodeSent(null)}
        />
      </AuthShell>
    )
  }

  return (
    <AuthShell welcomeBack={isLogin}>
      <form className="auth-form" onSubmit={handleSubmit} noValidate>
        <h1>{isLogin ? 'Log in' : 'Create an account'}</h1>
        <p className="muted">{isLogin ? 'Good to see you again.' : "We'll email you a code to confirm it's really you."}</p>

        <label className="field">
          <span>Email</span>
          <div className="input-icon">
            <Mail size={18} />
            <input type="email" autoComplete="email" placeholder="you@example.com" value={email} onChange={(e) => setEmail(e.target.value)} required />
          </div>
          {error?.fieldErrors.email && <small className="field-error">{error.fieldErrors.email}</small>}
        </label>

        <label className="field">
          <span>Password</span>
          <PasswordInput value={password} onChange={setPassword} isNew={!isLogin} placeholder={isLogin ? 'Your password' : 'At least 8 characters'} />
          {error?.fieldErrors.password && <small className="field-error">{error.fieldErrors.password}</small>}
        </label>

        {isLogin && (
          <p className="auth-aside small">
            <Link to="/forgot-password" state={{ email }}>Forgot password?</Link>
          </p>
        )}

        {error && Object.keys(error.fieldErrors).length === 0 && (
          <div className="alert alert-error" role="alert">
            {error.status === 401 ? 'Wrong email or password.' : error.message}
          </div>
        )}

        <button type="submit" className="btn btn-primary btn-lg btn-block" disabled={busy}>
          {busy ? 'Please wait…' : isLogin ? 'Log in' : 'Create account'} {!busy && <ArrowRight size={18} />}
        </button>

        <p className="muted center small">
          {isLogin ? (
            <>New to TixRush? <Link to="/register" state={{ from }}>Create an account</Link></>
          ) : (
            <>Already have an account? <Link to="/login" state={{ from }}>Log in</Link></>
          )}
        </p>
      </form>
    </AuthShell>
  )
}
