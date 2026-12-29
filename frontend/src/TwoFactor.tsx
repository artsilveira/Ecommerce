import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import QRCode from 'qrcode'
import { AuthError, disableTwoFactor, enableTwoFactor, startTwoFactor, twoFactorStatus } from './auth'
import type { Auth } from './auth'

const message = (error: unknown) => (error instanceof Error ? error.message : 'Não foi possível concluir a operação.')

export function CodeField({ value, onChange }: { value: string; onChange: (value: string) => void }) {
  return (
    <label className="filter-label" htmlFor="two-factor-code">
      Código de 6 números
      <input
        id="two-factor-code"
        className="field text-center text-2xl tracking-[0.4em]"
        inputMode="numeric"
        autoComplete="one-time-code"
        pattern="[0-9]{6}"
        required
        value={value}
        onChange={(event) => onChange(event.target.value.replace(/\D/g, '').slice(0, 6))}
      />
    </label>
  )
}

export function TwoFactorSettings({ auth }: { auth: Auth }) {
  const [enabled, setEnabled] = useState<boolean | null>(null)
  const [setup, setSetup] = useState<{ secret: string; qr: string } | null>(null)
  const [disabling, setDisabling] = useState(false)
  const [code, setCode] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const csrf = auth.session!.csrfToken
  useEffect(() => {
    let active = true
    twoFactorStatus()
      .then((status) => active && setEnabled(status.enabled))
      .catch((error) => {
        if (!active) return
        setError(message(error))
        if (error instanceof AuthError && error.status === 401) void auth.refresh()
      })
    return () => {
      active = false
    }
  }, [auth.refresh])
  async function run(action: () => Promise<void>) {
    if (busy) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await action()
    } catch (error) {
      setError(message(error))
      if (error instanceof AuthError && error.status === 401) void auth.refresh()
    } finally {
      setBusy(false)
    }
  }
  function begin() {
    void run(async () => {
      const result = await startTwoFactor(csrf)
      setSetup({ secret: result.secret, qr: await QRCode.toDataURL(result.uri, { margin: 1, width: 220 }) })
      setCode('')
    })
  }
  function confirm(event: FormEvent) {
    event.preventDefault()
    void run(async () => {
      await enableTwoFactor(csrf, code)
      setEnabled(true)
      setSetup(null)
      setCode('')
      setNotice('Pronto. A partir de agora, o login do painel pede o código do aplicativo.')
    })
  }
  function turnOff(event: FormEvent) {
    event.preventDefault()
    void run(async () => {
      await disableTwoFactor(csrf, code)
      setEnabled(false)
      setDisabling(false)
      setCode('')
      setNotice('Verificação em duas etapas desligada.')
    })
  }
  return (
    <section className="notice mt-8" aria-labelledby="two-factor-title">
      <h2 id="two-factor-title" className="text-lg font-semibold">
        Verificação em duas etapas
      </h2>
      {error && (
        <p role="alert" className="form-error mt-4">
          {error}
        </p>
      )}
      {notice && (
        <p role="status" className="form-success mt-4">
          {notice}
        </p>
      )}
      {enabled === null ? (
        !error && (
          <p role="status" className="mt-3 text-sm">
            Consultando…
          </p>
        )
      ) : enabled ? (
        <>
          <p className="mt-3 text-sm leading-relaxed">
            Ligada. Para entrar no painel, além da senha, é preciso o código que aparece no aplicativo do celular.
          </p>
          {disabling ? (
            <form className="mt-4 grid gap-4" onSubmit={turnOff}>
              <fieldset disabled={busy} className="grid gap-4 border-0 p-0">
                <p className="text-sm">Para desligar, digite o código que aparece agora no aplicativo.</p>
                <CodeField value={code} onChange={setCode} />
                <button className="button w-full" type="submit">
                  {busy ? 'Desligando…' : 'Desligar'}
                </button>
                <button className="text-link" type="button" onClick={() => setDisabling(false)}>
                  Manter ligada
                </button>
              </fieldset>
            </form>
          ) : (
            <button className="text-link mt-4" onClick={() => setDisabling(true)}>
              Desligar a verificação em duas etapas
            </button>
          )}
        </>
      ) : setup ? (
        <form className="mt-4 grid gap-4" onSubmit={confirm}>
          <fieldset disabled={busy} className="grid gap-4 border-0 p-0">
            <ol className="grid list-decimal gap-2 pl-5 text-sm leading-relaxed">
              <li>
                No celular, instale um aplicativo autenticador, como o Google Authenticator ou o Microsoft
                Authenticator.
              </li>
              <li>No aplicativo, toque em adicionar (+) e escolha ler código QR.</li>
              <li>Aponte a câmera para o quadrado abaixo.</li>
              <li>Digite aqui os 6 números que aparecem no aplicativo.</li>
            </ol>
            <img
              className="h-56 w-56 justify-self-center bg-white"
              src={setup.qr}
              alt="Código QR para o aplicativo autenticador"
            />
            <p className="text-xs text-stone-600">
              Se não conseguir ler o código QR, escolha digitar a chave no aplicativo e use:{' '}
              <code className="break-all font-mono">{setup.secret}</code>
            </p>
            <CodeField value={code} onChange={setCode} />
            <button className="button w-full" type="submit">
              {busy ? 'Confirmando…' : 'Confirmar e ligar'}
            </button>
            <button className="text-link" type="button" onClick={() => setSetup(null)}>
              Cancelar
            </button>
          </fieldset>
        </form>
      ) : (
        <>
          <p className="mt-3 text-sm leading-relaxed">
            Desligada. Com ela ligada, quem descobrir a senha do painel ainda precisa do seu celular para entrar.
          </p>
          <button className="button mt-4 w-full" disabled={busy} onClick={begin}>
            {busy ? 'Preparando…' : 'Ligar verificação em duas etapas'}
          </button>
        </>
      )}
    </section>
  )
}
