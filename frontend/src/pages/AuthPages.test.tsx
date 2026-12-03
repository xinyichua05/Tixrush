import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { forgotPassword, register, resendSignup, resetPassword, verifySignup } from '../api/auth'
import { ApiError } from '../api/client'
import { tokenStore } from '../auth/tokenStore'
import { fakeToken, testQueryClient } from '../test/setup'
import { ForgotPasswordPage } from './ForgotPasswordPage'
import { LoginPage } from './LoginPage'
import { RegisterPage } from './RegisterPage'
import { ResetPasswordPage } from './ResetPasswordPage'

vi.mock('../api/auth', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api/auth')>()), // keep needsCode() real
  login: vi.fn(),
  register: vi.fn(),
  verifySignup: vi.fn(),
  resendSignup: vi.fn(),
  forgotPassword: vi.fn(),
  resetPassword: vi.fn(),
}))

function renderAt(path: string) {
  render(
    <QueryClientProvider client={testQueryClient()}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/" element={<p>Home page</p>} />
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/forgot-password" element={<ForgotPasswordPage />} />
          <Route path="/reset-password" element={<ResetPasswordPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('signing up with an emailed code', () => {
  beforeEach(() => vi.resetAllMocks())

  it('asks for the code, and only the code creates the account and logs in', async () => {
    const user = userEvent.setup()
    vi.mocked(register).mockResolvedValue({ status: 'VERIFY_EMAIL', email: 'fan@example.com', resendAfterSeconds: 60 })
    renderAt('/register')

    await user.type(screen.getByLabelText('Email'), 'Fan@Example.com')
    await user.type(screen.getByLabelText('Password'), 'supersecret')
    await user.click(screen.getByRole('button', { name: /Create account/ }))

    expect(await screen.findByText('Check your email')).toBeInTheDocument()
    expect(screen.getByText('fan@example.com')).toBeInTheDocument()
    expect(screen.getByText(/send a new code in 60s/)).toBeInTheDocument()
    expect(tokenStore.get()).toBeNull() // no account yet

    const token = fakeToken()
    vi.mocked(verifySignup).mockResolvedValue({ token, expiresAt: '', role: 'USER' })
    await user.type(screen.getByLabelText('Code'), '04 29-17x') // only digits are kept
    await user.click(screen.getByRole('button', { name: /Confirm and create account/ }))

    expect(await screen.findByText('Home page')).toBeInTheDocument()
    expect(verifySignup).toHaveBeenCalledWith('fan@example.com', '042917')
    expect(tokenStore.get()).toBe(token)
  })

  it("shows the server's answer for a wrong code", async () => {
    const user = userEvent.setup()
    vi.mocked(register).mockResolvedValue({ status: 'VERIFY_EMAIL', email: 'fan@example.com', resendAfterSeconds: 60 })
    vi.mocked(verifySignup).mockRejectedValue(new ApiError(400, 'Wrong code. 4 tries left.'))
    renderAt('/register')

    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.type(screen.getByLabelText('Password'), 'supersecret')
    await user.click(screen.getByRole('button', { name: /Create account/ }))
    await user.type(await screen.findByLabelText('Code'), '000000')
    await user.click(screen.getByRole('button', { name: /Confirm/ }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Wrong code. 4 tries left.')
    expect(tokenStore.get()).toBeNull()
  })

  it('"send a new code" once the wait is over', async () => {
    const user = userEvent.setup()
    vi.mocked(register).mockResolvedValue({ status: 'VERIFY_EMAIL', email: 'fan@example.com', resendAfterSeconds: 0 })
    vi.mocked(resendSignup).mockResolvedValue({ status: 'VERIFY_EMAIL', email: 'fan@example.com', resendAfterSeconds: 60 })
    renderAt('/register')

    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.type(screen.getByLabelText('Password'), 'supersecret')
    await user.click(screen.getByRole('button', { name: /Create account/ }))
    await user.click(await screen.findByRole('button', { name: 'send a new code' }))

    expect(resendSignup).toHaveBeenCalledWith('fan@example.com')
    expect(await screen.findByText(/send a new code in 60s/)).toBeInTheDocument()
  })

  it('a server without email verification logs you in at once', async () => {
    const user = userEvent.setup()
    vi.mocked(register).mockResolvedValue({ token: fakeToken(), expiresAt: '', role: 'USER' })
    renderAt('/register')

    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.type(screen.getByLabelText('Password'), 'supersecret')
    await user.click(screen.getByRole('button', { name: /Create account/ }))

    expect(await screen.findByText('Home page')).toBeInTheDocument()
  })
})

describe('forgot / reset password', () => {
  beforeEach(() => vi.resetAllMocks())

  it('login links to "forgot password", which takes the typed email along', async () => {
    const user = userEvent.setup()
    vi.mocked(forgotPassword).mockResolvedValue(undefined)
    renderAt('/login')

    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.click(screen.getByRole('link', { name: 'Forgot password?' }))
    expect(screen.getByLabelText('Email')).toHaveValue('fan@example.com')

    await user.click(screen.getByRole('button', { name: /Email me a link/ }))
    expect(await screen.findByText('Check your email')).toBeInTheDocument()
    expect(forgotPassword).toHaveBeenCalledWith('fan@example.com')
  })

  it('reset: the passwords must match, then the new one logs you in', async () => {
    const user = userEvent.setup()
    const token = fakeToken()
    vi.mocked(resetPassword).mockResolvedValue({ token, expiresAt: '', role: 'USER' })
    renderAt('/reset-password?token=abc123')

    await user.type(screen.getByLabelText('New password'), 'brand-new-pw')
    await user.type(screen.getByLabelText(/^Repeat it/), 'brand-new-px')
    await user.click(screen.getByRole('button', { name: /Save new password/ }))
    expect(screen.getByText("The two passwords don't match.")).toBeInTheDocument()
    expect(resetPassword).not.toHaveBeenCalled()

    await user.clear(screen.getByLabelText(/^Repeat it/))
    await user.type(screen.getByLabelText(/^Repeat it/), 'brand-new-pw')
    await user.click(screen.getByRole('button', { name: /Save new password/ }))

    expect(await screen.findByText('Home page')).toBeInTheDocument()
    expect(resetPassword).toHaveBeenCalledWith('abc123', 'brand-new-pw')
    expect(tokenStore.get()).toBe(token)
  })

  it('a used or expired link offers a new one', async () => {
    const user = userEvent.setup()
    vi.mocked(resetPassword).mockRejectedValue(new ApiError(400, 'This reset link is invalid, already used or expired. Ask for a new one.'))
    renderAt('/reset-password?token=old')

    await user.type(screen.getByLabelText('New password'), 'brand-new-pw')
    await user.type(screen.getByLabelText(/^Repeat it/), 'brand-new-pw')
    await user.click(screen.getByRole('button', { name: /Save new password/ }))

    expect(await screen.findByRole('alert')).toHaveTextContent(/already used or expired/)
    expect(screen.getByRole('link', { name: 'Get a new link' })).toHaveAttribute('href', '/forgot-password')
  })

  it('a link without a token says so', () => {
    renderAt('/reset-password')
    expect(screen.getByText('This link is incomplete')).toBeInTheDocument()
  })
})
