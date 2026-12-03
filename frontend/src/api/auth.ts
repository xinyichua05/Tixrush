import { apiFetch } from './client'
import type { AuthResponse, VerifyEmailResponse } from './types'

export const login = (email: string, password: string) =>
  apiFetch<AuthResponse>('/api/auth/login', { method: 'POST', body: { email, password } })

/**
 * Step 1 of signing up. Usually answers VERIFY_EMAIL: a 6-digit code is on its way and there is
 * no account yet. (A server with email verification switched off answers with a token at once.)
 */
export const register = (email: string, password: string) =>
  apiFetch<AuthResponse | VerifyEmailResponse>('/api/auth/register', { method: 'POST', body: { email, password } })

/** Step 2: the code from the email. Creates the account and logs you in. */
export const verifySignup = (email: string, code: string) =>
  apiFetch<AuthResponse>('/api/auth/register/verify', { method: 'POST', body: { email, code } })

/** A new code (at most one a minute: a 429 says how long to wait). */
export const resendSignup = (email: string) =>
  apiFetch<VerifyEmailResponse>('/api/auth/register/resend', { method: 'POST', body: { email } })

/** Always succeeds, whether or not the email has an account (so nobody can probe for accounts). */
export const forgotPassword = (email: string) =>
  apiFetch<void>('/api/auth/password/forgot', { method: 'POST', body: { email } })

/** The token from the emailed link + a new password. Logs you in. */
export const resetPassword = (token: string, password: string) =>
  apiFetch<AuthResponse>('/api/auth/password/reset', { method: 'POST', body: { token, password } })

export function needsCode(res: AuthResponse | VerifyEmailResponse): res is VerifyEmailResponse {
  return !('token' in res) && res.status === 'VERIFY_EMAIL'
}
