import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { AuthError, registerCustomer } from './auth'
import type { Auth } from './auth'
import { EmailNotice } from './EmailConfirmation'
import { CodeField, TwoFactorSettings } from './TwoFactor'

export function PasswordField({
  id,
  label,
  value,
  onChange,
  registration = false,
  hint,
}: {
  id: string
  label: string
  value: string
  onChange: (value: string) => void
  registration?: boolean
  hint?: string
}) {
  const [visible, setVisible] = useState(false)
  return (
    <div className="filter-label">
      <label htmlFor={id}>{label}</label>
      <span className="password-field">
        <input
          id={id}
          className="field w-full"
          type={visible ? 'text' : 'password'}
          required
          value={value}
          autoComplete={registration ? 'new-password' : 'current-password'}
          aria-describedby={hint ? `${id}-hint` : undefined}
          onChange={(event) => onChange(event.target.value)}
        />
        <button
          type="button"
          className="password-toggle"
          aria-label={visible ? `Ocultar ${label.toLowerCase()}` : `Mostrar ${label.toLowerCase()}`}
          aria-pressed={visible}
          onClick={() => setVisible((v) => !v)}
        >
          {visible ? 'Ocultar' : 'Mostrar'}
        </button>
      </span>
      {hint && (
        <span id={`${id}-hint`} className="text-xs leading-relaxed text-stone-600">
          {hint}
        </span>
      )}
    </div>
  )
}

export default function Account({
  auth,
  mode,
  checkoutReturn = false,
}: {
  auth: Auth
  mode: 'login' | 'register' | 'account'
  checkoutReturn?: boolean
}) {
  const [name, setName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [registered, setRegistered] = useState(false)
  const [challenge, setChallenge] = useState('')
  const [code, setCode] = useState('')
  const heading = useRef<HTMLHeadingElement>(null)
  const message = useRef<HTMLDivElement>(null)
  const mounted = useRef(true)
  const submitting = useRef(false)
  const destination = (session: { user: { role: string } }) =>
    checkoutReturn ? 'checkout' : session.user.role === 'ADMIN' ? 'admin/orders' : 'account'
  const isRegister = mode === 'register' && !registered
  useEffect(() => {
    mounted.current = true
    heading.current?.focus()
    window.scrollTo(0, 0)
    return () => {
      mounted.current = false
    }
  }, [])
  useEffect(() => {
    if (error) message.current?.focus()
  }, [error])
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (submitting.current) return
    setError('')
    if (isRegister) {
      const size = Array.from(password).length
      if (size < 15 || size > 128 || !password.trim()) {
        setError('A senha deve conter de 15 a 128 caracteres e não pode conter apenas espaços.')
        return
      }
      if (password !== confirmation) {
        setError('As senhas não coincidem. Confira a confirmação.')
        return
      }
      if (!name.trim()) {
        setError('Informe seu nome.')
        return
      }
    }
    submitting.current = true
    setBusy(true)
    try {
      if (isRegister) {
        await registerCustomer(name, email, password)
        if (mounted.current) {
          setRegistered(true)
          setPassword('')
          setConfirmation('')
        }
      } else if (challenge) {
        const session = await auth.verifyCode(challenge, code)
        if (mounted.current) {
          setChallenge('')
          setCode('')
          window.location.hash = destination(session)
        }
      } else {
        const result = await auth.signIn(email, password)
        if (mounted.current) {
          setPassword('')
          if ('challenge' in result) setChallenge(result.challenge)
          else window.location.hash = destination(result)
        }
      }
    } catch (error) {
      if (mounted.current) {
        setError(error instanceof Error ? error.message : 'Não foi possível concluir a operação.')
        if (error instanceof AuthError && error.code === 'TWO_FACTOR_EXPIRED') {
          setChallenge('')
          setCode('')
        }
        if (challenge) setCode('')
      }
    } finally {
      submitting.current = false
      if (mounted.current) setBusy(false)
    }
  }
  async function logout() {
    if (submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      await auth.signOut()
      if (mounted.current) window.location.hash = 'login'
    } catch (error) {
      if (mounted.current) setError(error instanceof Error ? error.message : 'Não foi possível sair. Tente novamente.')
    } finally {
      submitting.current = false
      if (mounted.current) setBusy(false)
    }
  }
  const title =
    auth.status === 'authenticated'
      ? 'Minha conta'
      : challenge
        ? 'Código de verificação'
        : isRegister
          ? 'Crie a sua conta'
          : 'Bem-vindo de volta'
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
          Encontre peças que combinam com você e tenha o seu espaço na Casa das Molduras.
        </p>
        <a href="#catalog" className="text-link mt-8 inline-block">
          ← Explorar a coleção
        </a>
        <div className="account-decoration" aria-hidden="true">
          <span />
        </div>
      </aside>
      <section className="account-panel" aria-labelledby="account-title">
        <p className="eyebrow">Seu espaço</p>
        <h1 id="account-title" ref={heading} tabIndex={-1} className="display-title mt-3 text-3xl">
          {title}
        </h1>
        {error && (
          <div ref={message} tabIndex={-1} role="alert" className="form-error mt-6">
            {error}
          </div>
        )}
        {auth.status === 'checking' ? (
          <p role="status" className="mt-6">
            Verificando sua sessão…
          </p>
        ) : auth.status === 'error' ? (
          <div className="mt-6">
            <p role="alert">Não foi possível consultar sua sessão. Tente novamente antes de continuar.</p>
            <button className="button mt-5" onClick={() => void auth.refresh()}>
              Tentar novamente
            </button>
          </div>
        ) : auth.status === 'authenticated' ? (
          <div className="mt-6">
            <p className="text-stone-700">Você está conectado.</p>
            <EmailNotice auth={auth} action="fazer pedidos e pedir orçamentos" />
            <dl className="account-data mt-7">
              <div>
                <dt>Nome</dt>
                <dd>{auth.session.user.name}</dd>
              </div>
              <div>
                <dt>Email</dt>
                <dd>{auth.session.user.email}</dd>
              </div>
            </dl>
            <a href="#orders" className="button mt-8 w-full">
              Meus pedidos
            </a>
            <a href="#quotes" className="button mt-4 w-full">
              Meus orçamentos
            </a>
            <a href="#custom-orders" className="button mt-4 w-full">
              Minhas encomendas
            </a>
            <a href="#support" className="button mt-4 w-full">
              Atendimento
            </a>
            {auth.session.user.role === 'ADMIN' && (
              <a href="#admin/orders" className="button mt-4 w-full">
                Administrar pedidos
              </a>
            )}
            {auth.session.user.role === 'ADMIN' && (
              <a href="#admin/catalog" className="button mt-4 w-full">
                Administrar catálogo
              </a>
            )}
            {auth.session.user.role === 'ADMIN' && <TwoFactorSettings auth={auth} />}
            <a href="#catalog" className="text-link mt-5 inline-block">
              Continuar explorando
            </a>
            <button className="text-link mt-6 w-full py-2" disabled={busy} onClick={() => void logout()}>
              {busy ? 'Saindo…' : 'Sair da conta'}
            </button>
          </div>
        ) : (
          <>
            {registered && (
              <p role="status" className="form-success mt-6">
                Conta criada com sucesso. Enviamos um link de confirmação para o seu email. Entre com seu email e senha.
              </p>
            )}
            {challenge ? (
              <form className="mt-7" onSubmit={(event) => void submit(event)} aria-busy={busy}>
                <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
                  <p className="text-sm leading-relaxed text-stone-700">
                    Abra o aplicativo autenticador no celular e digite o código de 6 números da Casa das Molduras.
                  </p>
                  <CodeField value={code} onChange={setCode} />
                  <button className="button mt-1 w-full" type="submit">
                    {busy ? 'Conferindo…' : 'Confirmar código'}
                  </button>
                  <button
                    className="text-link"
                    type="button"
                    onClick={() => {
                      setChallenge('')
                      setCode('')
                      setError('')
                    }}
                  >
                    Voltar
                  </button>
                </fieldset>
              </form>
            ) : (
              <>
                {!registered && (
                  <p className="mt-4 text-sm leading-relaxed text-stone-600">
                    {isRegister ? 'Preencha os dados para começar.' : 'Entre com o email e a senha da sua conta.'}
                  </p>
                )}
                <form className="mt-7" onSubmit={(event) => void submit(event)} aria-busy={busy}>
                  <fieldset disabled={busy} className="grid gap-5 border-0 p-0">
                    {isRegister && (
                      <label className="filter-label" htmlFor="account-name">
                        Nome
                        <input
                          id="account-name"
                          className="field"
                          name="name"
                          autoComplete="name"
                          required
                          maxLength={150}
                          value={name}
                          onChange={(event) => setName(event.target.value)}
                        />
                      </label>
                    )}
                    <label className="filter-label" htmlFor="account-email">
                      Email
                      <input
                        id="account-email"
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
                    <PasswordField
                      id="account-password"
                      label="Senha"
                      value={password}
                      onChange={setPassword}
                      registration={isRegister}
                      hint={
                        isRegister
                          ? 'De 15 a 128 caracteres. Você pode usar uma frase; espaços são preservados.'
                          : undefined
                      }
                    />
                    {isRegister && (
                      <PasswordField
                        id="account-confirmation"
                        label="Confirmar senha"
                        value={confirmation}
                        onChange={setConfirmation}
                        registration
                      />
                    )}
                    {!isRegister && (
                      <a className="text-link -mt-2 justify-self-start text-sm" href="#forgot-password">
                        Esqueci minha senha
                      </a>
                    )}
                    {isRegister && (
                      <p className="text-sm leading-relaxed text-stone-600">
                        Ao criar a conta, seus dados serão usados como descrito na{' '}
                        <a className="inline-link" href="#privacidade">
                          política de privacidade
                        </a>
                        .
                      </p>
                    )}
                    <button className="button mt-1 w-full" type="submit">
                      {busy ? (isRegister ? 'Criando conta…' : 'Entrando…') : isRegister ? 'Criar conta' : 'Entrar'}
                    </button>
                  </fieldset>
                </form>
                <p className="mt-7 text-center text-sm text-stone-600">
                  {isRegister ? 'Já tem uma conta?' : 'Ainda não tem uma conta?'}{' '}
                  <a
                    className="text-link font-semibold"
                    href={
                      isRegister
                        ? checkoutReturn
                          ? '#login/checkout'
                          : '#login'
                        : checkoutReturn
                          ? '#register/checkout'
                          : '#register'
                    }
                  >
                    {isRegister ? 'Entrar' : 'Cadastre-se'}
                  </a>
                </p>
              </>
            )}
          </>
        )}
      </section>
    </main>
  )
}
