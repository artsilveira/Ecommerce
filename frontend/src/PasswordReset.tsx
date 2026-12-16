import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { PasswordField } from './Account'
import { confirmPasswordReset, requestPasswordReset } from './auth'
import type { Auth } from './auth'

export default function PasswordReset({ auth, token }: { auth: Auth; token?: string | null }) {
  const forgot = token === undefined
  const [resetToken] = useState(token ?? null)
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [done, setDone] = useState('')
  const heading = useRef<HTMLHeadingElement>(null)
  const message = useRef<HTMLDivElement>(null)
  const mounted = useRef(true)
  const submitting = useRef(false)
  useEffect(() => {
    mounted.current = true
    heading.current?.focus()
    window.scrollTo(0, 0)
    if (!forgot && resetToken) window.history.replaceState(null, '', '#reset-password')
    return () => {
      mounted.current = false
    }
  }, [forgot, resetToken])
  useEffect(() => {
    if (error || done) message.current?.focus()
  }, [error, done])
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (submitting.current) return
    setError('')
    if (!forgot) {
      const size = Array.from(password).length
      if (size < 15 || size > 128 || !password.trim()) {
        setError('A nova senha deve conter de 15 a 128 caracteres e não pode conter apenas espaços.')
        return
      }
      if (password !== confirmation) {
        setError('As senhas não coincidem. Confira a confirmação.')
        return
      }
    }
    submitting.current = true
    setBusy(true)
    try {
      if (forgot) {
        const result = await requestPasswordReset(email)
        if (mounted.current) setDone(result.message)
      } else if (resetToken) {
        const result = await confirmPasswordReset(resetToken, password)
        if (mounted.current) {
          setPassword('')
          setConfirmation('')
          setDone(result.message)
        }
        void auth.refresh()
      }
    } catch (error) {
      if (mounted.current) setError(error instanceof Error ? error.message : 'Não foi possível concluir a operação.')
    } finally {
      submitting.current = false
      if (mounted.current) setBusy(false)
    }
  }
  const title = forgot ? 'Esqueci minha senha' : 'Criar nova senha'
  return (
    <main className="shell account-layout py-12 md:py-20">
      <aside className="account-story">
        <p className="eyebrow">Casa das Molduras</p>
        <h2 className="display-title mt-5 text-4xl md:text-5xl">
          Um lugar para
          <br />
          <em>as suas histórias.</em>
        </h2>
        <p className="mt-6 max-w-sm leading-relaxed text-stone-700">
          Recupere o acesso à sua conta para acompanhar pedidos, orçamentos e encomendas.
        </p>
        <a href="#catalog" className="text-link mt-8 inline-block">
          ← Explorar a coleção
        </a>
        <div className="account-decoration" aria-hidden="true">
          <span />
        </div>
      </aside>
      <section className="account-panel" aria-labelledby="reset-title">
        <p className="eyebrow">Seu espaço</p>
        <h1 id="reset-title" ref={heading} tabIndex={-1} className="display-title mt-3 text-3xl">
          {title}
        </h1>
        {error && (
          <div ref={message} tabIndex={-1} role="alert" className="form-error mt-6">
            {error}
          </div>
        )}
        {done ? (
          <div className="mt-6">
            <div ref={message} tabIndex={-1} role="status" className="form-success">
              {done}
            </div>
            {forgot && (
              <p className="mt-5 text-sm leading-relaxed text-stone-600">
                O link vale por 30 minutos e pode ser usado uma única vez. Se não receber, confira o email digitado e
                tente novamente.
              </p>
            )}
            <a href="#login" className="button mt-7 w-full">
              {forgot ? 'Voltar para entrar' : 'Entrar com a nova senha'}
            </a>
          </div>
        ) : !forgot && !resetToken ? (
          <div className="mt-6">
            <p role="alert">
              Este link de redefinição está incompleto. Abra o link mais recente recebido por email ou solicite outro.
            </p>
            <a href="#forgot-password" className="button mt-7 w-full">
              Solicitar novo link
            </a>
          </div>
        ) : (
          <>
            <p className="mt-4 text-sm leading-relaxed text-stone-600">
              {forgot
                ? 'Informe o email da sua conta. Enviaremos um link para você criar uma nova senha.'
                : 'Escolha uma nova senha para a sua conta. As sessões abertas serão encerradas.'}
            </p>
            <form className="mt-7" onSubmit={(event) => void submit(event)} aria-busy={busy}>
              <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
                {forgot ? (
                  <label className="filter-label" htmlFor="reset-email">
                    Email
                    <input
                      id="reset-email"
                      className="field"
                      name="email"
                      type="email"
                      autoComplete="email"
                      required
                      maxLength={254}
                      value={email}
                      onChange={(event) => setEmail(event.target.value)}
                    />
                  </label>
                ) : (
                  <>
                    <PasswordField
                      id="reset-password"
                      label="Nova senha"
                      value={password}
                      onChange={setPassword}
                      registration
                      hint="De 15 a 128 caracteres. Você pode usar uma frase; espaços são preservados."
                    />
                    <PasswordField
                      id="reset-confirmation"
                      label="Confirmar nova senha"
                      value={confirmation}
                      onChange={setConfirmation}
                      registration
                    />
                  </>
                )}
                <button className="button mt-1 w-full" type="submit">
                  {busy ? (forgot ? 'Enviando…' : 'Salvando…') : forgot ? 'Enviar link' : 'Salvar nova senha'}
                </button>
              </fieldset>
            </form>
            <p className="mt-7 text-center text-sm text-stone-600">
              Lembrou a senha?{' '}
              <a className="text-link font-semibold" href="#login">
                Entrar
              </a>
            </p>
          </>
        )}
      </section>
    </main>
  )
}
