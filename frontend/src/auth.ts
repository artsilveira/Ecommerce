import { useCallback, useEffect, useRef, useState } from 'react'

export interface User {
  id: number
  name: string
  email: string
  role: string
  emailVerified?: boolean
}
interface Session {
  user: User
  csrfToken: string
}
type AuthState =
  { status: 'checking' | 'anonymous' | 'error'; session: null } | { status: 'authenticated'; session: Session }

export class AuthError extends Error {
  constructor(
    public status: number,
    public code: string,
    message: string,
  ) {
    super(message)
  }
}

async function authRequest<T>(path: string, options: RequestInit = {}): Promise<T> {
  let response: Response
  try {
    response = await fetch(`/api/auth/${path}`, { ...options, credentials: 'same-origin', cache: 'no-store' })
  } catch {
    throw new AuthError(0, 'NETWORK_ERROR', 'Não foi possível conectar. Verifique sua conexão e tente novamente.')
  }
  if (!response.ok) {
    const body = (await response.json().catch(() => ({}))) as { error?: string; message?: string }
    const code = body.error ?? 'UNKNOWN_ERROR'
    const message =
      (code === 'INVALID_TWO_FACTOR_CODE' || code.startsWith('TWO_FACTOR_')) && body.message
        ? body.message
        : response.status === 401
          ? 'Email ou senha inválidos, ou sessão expirada.'
          : (code === 'TOO_MANY_ATTEMPTS' ||
                code === 'SERVER_BUSY' ||
                code === 'WEAK_PASSWORD' ||
                code === 'TOO_MANY_CONFIRMATION_EMAILS' ||
                code === 'EMAIL_ALREADY_VERIFIED') &&
              body.message
            ? body.message
            : code === 'EMAIL_ALREADY_REGISTERED'
              ? 'Este email já está cadastrado. Entre na sua conta.'
              : code === 'INVALID_CONFIRMATION_TOKEN'
                ? 'Este link de confirmação é inválido, já foi usado ou expirou. Entre na sua conta e peça um novo link.'
                : code === 'INVALID_RESET_TOKEN'
                  ? 'Este link de redefinição é inválido, já foi usado ou expirou. Solicite um novo link.'
                  : code === 'INVALID_PASSWORD'
                    ? 'A nova senha deve conter de 15 a 128 caracteres e não pode conter apenas espaços.'
                    : code === 'INVALID_PASSWORD_RESET'
                      ? 'Confira o email informado e tente novamente.'
                      : response.status === 403
                        ? 'Não foi possível validar a sessão. Atualize a página e tente novamente.'
                        : response.status === 400
                          ? 'Confira os dados informados. O cadastro exige nome, email válido e senha de 15 a 128 caracteres.'
                          : 'Não foi possível concluir a operação. Tente novamente em instantes.'
    throw new AuthError(response.status, code, message)
  }
  if (response.status === 204) return undefined as T
  return (await response.json()) as T
}

const jsonOptions = (body: object): RequestInit => ({
  method: 'POST',
  headers: { 'Content-Type': 'application/json; charset=utf-8' },
  body: JSON.stringify(body),
})

export function registerCustomer(name: string, email: string, password: string) {
  return authRequest<User>('register', jsonOptions({ name, email, password }))
}

export function requestPasswordReset(email: string) {
  return authRequest<{ message: string }>('password-reset/request', jsonOptions({ email }))
}

export function confirmPasswordReset(token: string, password: string) {
  return authRequest<{ message: string }>('password-reset/confirm', jsonOptions({ token, password }))
}

export function confirmEmail(token: string) {
  return authRequest<{ confirmed: boolean }>('email-verification/confirm', jsonOptions({ token }))
}

export function resendEmailConfirmation(csrfToken: string) {
  return authRequest<{ email: string }>('email-verification/resend', {
    method: 'POST',
    headers: { 'X-CSRF-Token': csrfToken },
  })
}

export function twoFactorStatus() {
  return authRequest<{ enabled: boolean }>('two-factor')
}

export function startTwoFactor(csrfToken: string) {
  return authRequest<{ secret: string; uri: string }>('two-factor/setup', {
    method: 'POST',
    headers: { 'X-CSRF-Token': csrfToken },
  })
}

function codeOptions(csrfToken: string, code: string): RequestInit {
  const options = jsonOptions({ code })
  return { ...options, headers: { ...(options.headers as Record<string, string>), 'X-CSRF-Token': csrfToken } }
}

export function enableTwoFactor(csrfToken: string, code: string) {
  return authRequest<{ enabled: boolean }>('two-factor/enable', codeOptions(csrfToken, code))
}

export function disableTwoFactor(csrfToken: string, code: string) {
  return authRequest<{ enabled: boolean }>('two-factor/disable', codeOptions(csrfToken, code))
}

export function useAuth() {
  const [state, setState] = useState<AuthState>({ status: 'checking', session: null })
  const generation = useRef(0)
  const refresh = useCallback(async () => {
    const current = ++generation.current
    setState({ status: 'checking', session: null })
    try {
      const session = await authRequest<Session>('me')
      if (generation.current === current) setState({ status: 'authenticated', session })
    } catch (error) {
      if (generation.current === current)
        setState({ status: error instanceof AuthError && error.status === 401 ? 'anonymous' : 'error', session: null })
    }
  }, [])
  useEffect(() => {
    void refresh()
    return () => {
      generation.current++
    }
  }, [refresh])

  async function signIn(email: string, password: string): Promise<{ challenge: string } | Session> {
    const current = ++generation.current
    const result = await authRequest<Session | { twoFactorRequired: true; challenge: string }>(
      'login',
      jsonOptions({ email, password }),
    )
    if ('twoFactorRequired' in result) return { challenge: result.challenge }
    if (generation.current === current) setState({ status: 'authenticated', session: result })
    return result
  }
  async function verifyCode(challenge: string, code: string) {
    const current = ++generation.current
    const session = await authRequest<Session>('login/verify', jsonOptions({ challenge, code }))
    if (generation.current === current) setState({ status: 'authenticated', session })
    return session
  }
  async function signOut() {
    if (!state.session) return
    const current = ++generation.current
    try {
      await authRequest<void>('logout', { method: 'POST', headers: { 'X-CSRF-Token': state.session.csrfToken } })
    } catch (error) {
      if (!(error instanceof AuthError && error.status === 401)) throw error
    }
    if (generation.current === current) setState({ status: 'anonymous', session: null })
  }
  return { ...state, refresh, signIn, verifyCode, signOut }
}
export type Auth = ReturnType<typeof useAuth>
