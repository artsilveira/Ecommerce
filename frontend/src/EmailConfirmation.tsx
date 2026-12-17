import { useEffect, useRef, useState } from 'react'
import { AuthError, confirmEmail, resendEmailConfirmation } from './auth'
import type { Auth } from './auth'

export function EmailNotice({ auth, action }: { auth: Auth; action: string }) {
  const [busy, setBusy] = useState(false)
  const [sent, setSent] = useState('')
  const [error, setError] = useState('')
  if (auth.status !== 'authenticated' || auth.session.user.emailVerified !== false) return null
  const session = auth.session
  async function resend() {
    setBusy(true)
    setError('')
    setSent('')
    try {
      const result = await resendEmailConfirmation(session.csrfToken)
      setSent(`Enviamos um novo link para ${result.email}. Confira também a caixa de spam.`)
    } catch (error) {
      if (error instanceof AuthError && error.code === 'EMAIL_ALREADY_VERIFIED') void auth.refresh()
      setError(error instanceof Error ? error.message : 'Não foi possível enviar o link.')
    } finally {
      setBusy(false)
    }
  }
  return (
    <section className="notice mt-6" aria-labelledby="email-notice-title">
      <h2 id="email-notice-title" className="display-title text-xl">
        Confirme seu email
      </h2>
      <p className="mt-3 text-sm leading-relaxed">
        Para {action}, confirme seu email pelo link que enviamos para <strong>{session.user.email}</strong>. Depois de
        confirmar, atualize esta página.
      </p>
      {sent && (
        <p role="status" className="form-success mt-4">
          {sent}
        </p>
      )}
      {error && (
        <p role="alert" className="form-error mt-4">
          {error}
        </p>
      )}
      <div className="mt-4 flex flex-wrap gap-4">
        <button className="button" disabled={busy} onClick={() => void resend()}>
          {busy ? 'Enviando…' : 'Reenviar link'}
        </button>
        <button className="text-link text-sm" onClick={() => void auth.refresh()}>
          Já confirmei
        </button>
      </div>
    </section>
  )
}

type Result = { state: 'checking' } | { state: 'confirmed' } | { state: 'failed'; message: string }

export default function ConfirmEmail({ auth, token: initialToken }: { auth: Auth; token: string | null }) {
  const [token] = useState(initialToken)
  const [result, setResult] = useState<Result>(
    token ? { state: 'checking' } : { state: 'failed', message: 'Este link de confirmação está incompleto.' },
  )
  const started = useRef<string | null>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  const refresh = auth.refresh
  useEffect(() => {
    heading.current?.focus()
    window.scrollTo(0, 0)
    if (token) window.history.replaceState(null, '', '#confirm-email')
  }, [token])
  useEffect(() => {
    if (!token || started.current === token) return
    started.current = token
    confirmEmail(token)
      .then(() => {
        setResult({ state: 'confirmed' })
        void refresh()
      })
      .catch((error) =>
        setResult({
          state: 'failed',
          message: error instanceof Error ? error.message : 'Não foi possível confirmar o email.',
        }),
      )
  }, [token, refresh])
  return (
    <main className="shell py-10 md:py-16">
      <p className="eyebrow">Sua conta</p>
      <h1 ref={heading} tabIndex={-1} className="display-title mt-3 text-4xl">
        Confirmação de email
      </h1>
      {result.state === 'checking' && (
        <p role="status" className="notice mt-8">
          Confirmando seu email…
        </p>
      )}
      {result.state === 'confirmed' && (
        <div className="notice mt-8">
          <p role="status" className="form-success">
            Email confirmado. Agora você já pode fazer pedidos e pedir orçamentos.
          </p>
          <a className="button mt-5" href="#catalog">
            Ver a coleção
          </a>
        </div>
      )}
      {result.state === 'failed' && (
        <div className="notice mt-8">
          <p role="alert" className="form-error">
            {result.message}
          </p>
          <a className="button mt-5" href={auth.status === 'authenticated' ? '#account' : '#login'}>
            {auth.status === 'authenticated' ? 'Ir para minha conta' : 'Entrar na conta'}
          </a>
        </div>
      )}
    </main>
  )
}
