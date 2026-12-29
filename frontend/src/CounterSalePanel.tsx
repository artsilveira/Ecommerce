import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { AccountGate } from './Checkout'
import { currency, dimension } from './api'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import type { InventoryDetail, InventoryPage } from './inventory'
import { clearPendingSale, paymentNames, readPendingSale, savePendingSale } from './counterSales'
import type { CounterSale, CounterSalePage, CounterSaleResult, PendingCounterSale } from './counterSales'

interface Line {
  variantId: number
  productName: string
  sku: string
  finish: string
  price: number
  available: number
  quantity: string
}
const message = (error: unknown) => (error instanceof Error ? error.message : 'Não foi possível concluir a operação.')
const cents = (value: number) => Math.round(value * 100)

function SaleList({ auth }: { auth: Auth }) {
  const [page, setPage] = useState(1)
  const resource = useOrderData<CounterSalePage>(`/api/admin/counter-sales?page=${page}`, auth.session!.user.id)
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  return (
    <>
      <a className="button mt-8" href="#admin/counter-sales/new">
        Registrar venda de balcão
      </a>
      {resource.loading ? (
        <p role="status" className="mt-8">
          Carregando vendas…
        </p>
      ) : resource.error ? (
        <div className="notice mt-8">
          <p role="alert">{resource.error.message}</p>
          <button className="button mt-5" onClick={resource.refresh}>
            Tentar novamente
          </button>
        </div>
      ) : (
        resource.data && (
          <>
            {resource.data.items.length ? (
              <ul className="admin-order-list mt-8">
                {resource.data.items.map((sale) => (
                  <li key={sale.id}>
                    <a href={`#admin/counter-sales/${sale.id}`}>
                      <p className="eyebrow">
                        Venda #{sale.id} · {orderDate(sale.createdAt)}
                      </p>
                      <h2 className="display-title mt-3 text-2xl">{currency(sale.total)}</h2>
                      <p className="mt-3 text-sm">
                        {paymentNames[sale.paymentMethod] ?? sale.paymentMethod} · {sale.unitCount} unidades em{' '}
                        {sale.itemCount} {sale.itemCount === 1 ? 'item' : 'itens'}
                      </p>
                      <p className="mt-2 text-sm">
                        {sale.customerName ? `Cliente: ${sale.customerName} · ` : ''}Registrada por {sale.performerName}
                      </p>
                      <span className="text-link mt-4 inline-block">Ver venda →</span>
                    </a>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice mt-8">Nenhuma venda de balcão registrada.</p>
            )}
            <nav aria-label="Paginação das vendas" className="mt-8 flex items-center justify-center gap-6">
              <button className="text-link py-3" disabled={page === 1} onClick={() => setPage((value) => value - 1)}>
                ← Anterior
              </button>
              <span>Página {resource.data.page}</span>
              <button
                className="text-link py-3"
                disabled={!resource.data.hasNext}
                onClick={() => setPage((value) => value + 1)}
              >
                Próxima →
              </button>
            </nav>
          </>
        )
      )}
    </>
  )
}

function NewSale({ auth }: { auth: Auth }) {
  const session = auth.session!
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<InventoryPage | null>(null)
  const [searching, setSearching] = useState(false)
  const [lines, setLines] = useState<Line[]>([])
  const [payment, setPayment] = useState('CASH')
  const [customer, setCustomer] = useState('')
  const [notes, setNotes] = useState('')
  const [pending, setPending] = useState<PendingCounterSale | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [storageError, setStorageError] = useState('')
  const submitting = useRef(false)
  useEffect(() => {
    try {
      setPending(readPendingSale(session.user.id))
    } catch (error) {
      setStorageError(message(error))
    }
  }, [session.user.id])
  const total = lines.reduce((sum, line) => sum + cents(line.price) * (Number(line.quantity) || 0), 0) / 100
  async function search(event: FormEvent) {
    event.preventDefault()
    setSearching(true)
    setError('')
    try {
      setResults(
        await orderRequest<InventoryPage>(
          `/api/admin/inventory?${new URLSearchParams({ page: '1', ...(query.trim() ? { q: query.trim() } : {}) })}`,
        ),
      )
    } catch (error) {
      setError(message(error))
      if (error instanceof OrderError && (error.status === 401 || error.status === 403)) void auth.refresh()
    } finally {
      setSearching(false)
    }
  }
  function add(item: InventoryPage['items'][number]) {
    setLines((current) =>
      current.some((line) => line.variantId === item.variantId)
        ? current
        : [
            ...current,
            {
              variantId: item.variantId,
              productName: item.productName,
              sku: item.sku,
              finish: item.finish,
              price: item.price,
              available: item.availableQuantity,
              quantity: '1',
            },
          ],
    )
  }
  async function refreshLines() {
    const updated = await Promise.all(
      lines.map(async (line) => {
        try {
          const detail = await orderRequest<InventoryDetail>(`/api/admin/inventory/${line.variantId}`)
          return { ...line, price: detail.item.price, available: detail.item.availableQuantity }
        } catch {
          return line
        }
      }),
    )
    setLines(updated)
  }
  function finish(result: CounterSaleResult) {
    clearPendingSale(session.user.id)
    setPending(null)
    window.location.hash = `#admin/counter-sales/${result.sale.id}`
  }
  async function confirm(event?: FormEvent) {
    event?.preventDefault()
    if (submitting.current || storageError) return
    setError('')
    let operation = pending
    if (!operation) {
      if (!lines.length) {
        setError('Adicione ao menos um produto.')
        return
      }
      const invalid = lines.find(
        (line) =>
          !/^[1-9][0-9]{0,3}$/.test(line.quantity) ||
          Number(line.quantity) > 1000 ||
          Number(line.quantity) > line.available,
      )
      if (invalid) {
        setError(
          `Revise a quantidade de ${invalid.sku}: informe de 1 até ${Math.min(invalid.available, 1000)} unidades.`,
        )
        return
      }
      try {
        operation = savePendingSale(session.user.id, {
          items: lines.map((line) => ({ variantId: line.variantId, quantity: Number(line.quantity) })),
          paymentMethod: payment,
          customerName: customer.trim() || null,
          notes: notes.trim() || null,
          expectedTotal: total,
        })
      } catch (error) {
        setStorageError(message(error))
        return
      }
      setPending(operation)
    }
    submitting.current = true
    setBusy(true)
    try {
      let result: CounterSaleResult
      try {
        result = await orderRequest<CounterSaleResult>(
          '/api/admin/counter-sales',
          postOptions(session.csrfToken, operation.body, operation.key),
        )
      } catch (error) {
        if (!(error instanceof OrderError) || error.code !== 'NETWORK_ERROR') throw error
        result = await orderRequest<CounterSaleResult>(`/api/admin/counter-sales/by-key/${operation.key}`)
      }
      finish(result)
    } catch (error) {
      setError(message(error))
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (
          [
            'INSUFFICIENT_STOCK',
            'COUNTER_SALE_PRICE_CHANGED',
            'VARIANT_NOT_FOUND',
            'INVALID_COUNTER_SALE',
            'COUNTER_SALE_IDEMPOTENCY_CONFLICT',
            'COUNTER_SALE_LIMIT_EXCEEDED',
          ].includes(error.code)
        ) {
          clearPendingSale(session.user.id)
          setPending(null)
          if (lines.length) await refreshLines()
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  if (pending)
    return (
      <section className="notice mt-8">
        <p className="font-semibold">Venda pendente de confirmação</p>
        <p className="mt-3 text-sm">
          {pending.body.items.length} {pending.body.items.length === 1 ? 'item' : 'itens'} ·{' '}
          {currency(pending.body.expectedTotal)} · {paymentNames[pending.body.paymentMethod]}
        </p>
        <p className="mt-3 text-sm">
          A resposta do servidor não chegou. Recupere o resultado antes de montar outra venda; a mesma confirmação será
          reutilizada, sem baixar o estoque duas vezes.
        </p>
        {error && (
          <p role="alert" className="form-error mt-4">
            {error}
          </p>
        )}
        <button className="button mt-5" disabled={busy} onClick={() => void confirm()}>
          {busy ? 'Verificando…' : 'Recuperar ou confirmar venda'}
        </button>
      </section>
    )
  return (
    <>
      <form className="filter-panel mt-8 flex flex-wrap items-end gap-5" onSubmit={(event) => void search(event)}>
        <label className="filter-label flex-1">
          Buscar produto, cor ou código
          <input
            className="field"
            type="search"
            maxLength={160}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </label>
        <button className="button" type="submit" disabled={searching}>
          {searching ? 'Buscando…' : 'Buscar'}
        </button>
      </form>
      {results &&
        (results.items.length ? (
          <ul className="admin-history mt-6" aria-label="Resultados da busca">
            {results.items.map((item) => (
              <li key={item.variantId} className="flex flex-wrap items-center justify-between gap-4">
                <div>
                  <p className="font-semibold">{item.productName}</p>
                  <p className="mt-1 text-sm">
                    {item.sku} · {item.finish} · {currency(item.price)}
                  </p>
                  <p className="mt-1 text-sm">
                    {item.availableQuantity > 0 ? `${item.availableQuantity} disponíveis` : 'Sem unidades disponíveis'}
                    {item.reservedQuantity > 0 && ` · ${item.reservedQuantity} reservadas para pedidos`}
                  </p>
                </div>
                <button
                  className="text-link"
                  disabled={item.availableQuantity < 1 || lines.some((line) => line.variantId === item.variantId)}
                  onClick={() => add(item)}
                  aria-label={`Adicionar ${item.sku}`}
                >
                  {lines.some((line) => line.variantId === item.variantId) ? 'Adicionado' : 'Adicionar'}
                </button>
              </li>
            ))}
          </ul>
        ) : (
          <p className="notice mt-6">Nenhum produto encontrado. Tente uma palavra só, como a cor ou o nome.</p>
        ))}
      <form className="admin-card mt-8" onSubmit={(event) => void confirm(event)} aria-labelledby="sale-title">
        <h2 id="sale-title" className="display-title text-2xl">
          Itens da venda
        </h2>
        {lines.length ? (
          <ul className="admin-history mt-6">
            {lines.map((line) => (
              <li key={line.variantId} className="grid gap-3 sm:grid-cols-[1fr_auto_auto] sm:items-end">
                <div>
                  <p className="font-semibold">{line.productName}</p>
                  <p className="mt-1 text-sm">
                    {line.sku} · {line.finish} · {currency(line.price)} · {line.available} disponíveis
                  </p>
                </div>
                <label className="filter-label">
                  Quantidade de {line.sku}
                  <input
                    className="field"
                    inputMode="numeric"
                    value={line.quantity}
                    onChange={(event) => {
                      const quantity = event.target.value
                      setLines((current) =>
                        current.map((item) => (item.variantId === line.variantId ? { ...item, quantity } : item)),
                      )
                    }}
                  />
                </label>
                <button
                  type="button"
                  className="text-link py-3"
                  onClick={() => setLines((current) => current.filter((item) => item.variantId !== line.variantId))}
                  aria-label={`Remover ${line.sku}`}
                >
                  Remover
                </button>
              </li>
            ))}
          </ul>
        ) : (
          <p className="mt-5 text-sm text-stone-600">Busque e adicione os produtos vendidos na loja.</p>
        )}
        <fieldset disabled={busy || Boolean(storageError)} className="mt-6 grid gap-5 border-0 p-0 sm:grid-cols-2">
          <label className="filter-label">
            Forma de pagamento
            <select className="field" value={payment} onChange={(event) => setPayment(event.target.value)}>
              {Object.entries(paymentNames).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </label>
          <label className="filter-label">
            Nome do cliente (opcional)
            <input
              className="field"
              maxLength={150}
              value={customer}
              onChange={(event) => setCustomer(event.target.value)}
            />
          </label>
          <label className="filter-label sm:col-span-2">
            Observação (opcional)
            <input className="field" maxLength={500} value={notes} onChange={(event) => setNotes(event.target.value)} />
          </label>
          <p className="display-title text-3xl sm:col-span-2">Total: {currency(total)}</p>
          <p className="text-sm text-stone-600 sm:col-span-2">
            O pagamento é recebido na loja e apenas registrado aqui. Unidades reservadas para pedidos online não podem
            ser vendidas no balcão.
          </p>
          <button className="button sm:col-span-2" type="submit">
            {busy ? 'Registrando…' : 'Confirmar venda'}
          </button>
        </fieldset>
        {error && (
          <p role="alert" className="form-error mt-5">
            {error}
          </p>
        )}
        {storageError && (
          <p role="alert" className="form-error mt-5">
            {storageError}
          </p>
        )}
      </form>
    </>
  )
}

function SaleDetails({ auth, id }: { auth: Auth; id: string }) {
  const resource = useOrderData<CounterSale>(`/api/admin/counter-sales/${id}`, auth.session!.user.id)
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  if (resource.loading)
    return (
      <p className="mt-8" role="status">
        Carregando venda…
      </p>
    )
  if (resource.error || !resource.data)
    return (
      <div className="notice mt-8">
        <p role="alert">{resource.error?.message ?? 'Venda indisponível.'}</p>
        <button className="button mt-5" onClick={resource.refresh}>
          Tentar novamente
        </button>
      </div>
    )
  const sale = resource.data
  const low = sale.items.filter((line) => line.lowStock)
  return (
    <>
      <section className="admin-card mt-8">
        <p className="eyebrow">{orderDate(sale.createdAt)}</p>
        <p className="display-title mt-3 text-3xl">{currency(sale.total)}</p>
        <dl className="account-data mt-6">
          <div>
            <dt>Pagamento</dt>
            <dd>{paymentNames[sale.paymentMethod] ?? sale.paymentMethod}</dd>
          </div>
          <div>
            <dt>Cliente</dt>
            <dd>{sale.customerName ?? 'Não informado'}</dd>
          </div>
          <div>
            <dt>Registrada por</dt>
            <dd>{sale.performerName}</dd>
          </div>
        </dl>
        {sale.notes && <p className="mt-5 break-words text-sm">Observação: {sale.notes}</p>}
      </section>
      {low.length > 0 && (
        <div className="notice mt-6" role="status">
          <p className="font-semibold">Estoque baixo após a venda</p>
          <ul className="mt-3 text-sm">
            {low.map((line) => (
              <li key={line.variantId}>
                <a className="text-link" href={`#admin/inventory/${line.variantId}`}>
                  {line.sku}: {line.availableNow} disponíveis
                </a>
              </li>
            ))}
          </ul>
        </div>
      )}
      <section className="admin-card mt-6" aria-labelledby="sale-items">
        <h2 id="sale-items" className="display-title text-2xl">
          Itens
        </h2>
        <ul className="admin-history mt-6">
          {sale.items.map((line) => (
            <li key={line.variantId}>
              <p className="font-semibold">{line.productName}</p>
              <p className="mt-2 text-sm">
                {line.sku} · {line.finish} · {dimension(line.widthCm)} × {dimension(line.heightCm)} cm
              </p>
              <p className="mt-2 text-sm">
                {line.quantity} × {currency(line.unitPrice)} = {currency(line.lineTotal)}
              </p>
            </li>
          ))}
        </ul>
      </section>
    </>
  )
}

export default function CounterSalePanel({ auth, id, create }: { auth: Auth; id?: string; create: boolean }) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id, create])
  return (
    <main className="shell py-10 md:py-16">
      <a className="text-link" href={id || create ? '#admin/counter-sales' : '#admin/orders'}>
        {id || create ? '← Vendas de balcão' : '← Pedidos da loja'}
      </a>
      <p className="eyebrow mt-8">Administração · Balcão</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {create ? 'Registrar venda de balcão' : id ? `Venda de balcão #${id}` : 'Vendas de balcão'}
      </h1>
      {auth.status !== 'authenticated' ? (
        <AccountGate auth={auth} />
      ) : auth.session.user.role !== 'ADMIN' ? (
        <p role="alert" className="notice mt-8">
          Acesso restrito à administração.
        </p>
      ) : create ? (
        <NewSale key={auth.session.user.id} auth={auth} />
      ) : id ? (
        <SaleDetails key={id} auth={auth} id={id} />
      ) : (
        <SaleList auth={auth} />
      )}
    </main>
  )
}
