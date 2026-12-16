import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import type { Auth } from './auth'
import { AccountGate } from './Checkout'
import { OrderError, orderDate, orderRequest, postOptions, useOrderData } from './orders'
import { clearAdjustment, movementNames, readAdjustment, saveAdjustment, signedQuantity } from './inventory'
import type { InventoryDetail, InventoryItem, InventoryPage, PendingAdjustment, StockAdjustment } from './inventory'

function StockNumbers({ item }: { item: InventoryItem }) {
  return (
    <dl className="inventory-counts mt-5">
      <div>
        <dt>Físico</dt>
        <dd>{item.stockQuantity}</dd>
      </div>
      <div>
        <dt>Reservado</dt>
        <dd>{item.reservedQuantity}</dd>
      </div>
      <div>
        <dt>Disponível</dt>
        <dd>{item.availableQuantity}</dd>
      </div>
    </dl>
  )
}
function InventoryList({ userId, onDenied }: { userId: number; onDenied: () => void }) {
  const [query, setQuery] = useState('')
  const [low, setLow] = useState(false)
  const [applied, setApplied] = useState({ q: '', low: false })
  const [page, setPage] = useState(1)
  const params = new URLSearchParams({ page: String(page) })
  if (applied.q) params.set('q', applied.q)
  if (applied.low) params.set('lowStock', 'true')
  const resource = useOrderData<InventoryPage>(`/api/admin/inventory?${params}`, userId)
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) onDenied()
  }, [resource.error, onDenied])
  function filter(event: FormEvent) {
    event.preventDefault()
    setApplied({ q: query.trim(), low })
    setPage(1)
  }
  return (
    <>
      <form className="filter-panel mt-8 flex flex-wrap items-end gap-5" onSubmit={filter}>
        <label className="filter-label flex-1">
          Buscar SKU ou produto
          <input
            className="field"
            type="search"
            maxLength={160}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </label>
        <label className="inventory-checkbox">
          <input type="checkbox" checked={low} onChange={(event) => setLow(event.target.checked)} />
          Somente estoque baixo
        </label>
        <button type="submit" className="button">
          Filtrar estoque
        </button>
        <button
          type="button"
          className="text-link py-3"
          onClick={() => {
            setQuery('')
            setLow(false)
            setApplied({ q: '', low: false })
            setPage(1)
          }}
        >
          Limpar filtros
        </button>
      </form>
      <p className="mt-5 text-sm text-stone-600">
        Estoque baixo: menos de 3 unidades disponíveis. Inclui variações e produtos inativos.
      </p>
      {resource.loading ? (
        <p role="status" className="mt-8">
          Consultando estoque…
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
            <p className="mt-6 text-sm">
              Página {resource.data.page} · {resource.data.items.length} variações nesta página
            </p>
            {resource.data.items.length ? (
              <ul className="admin-order-list mt-5">
                {resource.data.items.map((item) => (
                  <li key={item.variantId}>
                    <a href={`#admin/inventory/${item.variantId}`}>
                      <p className="eyebrow break-words">{item.sku}</p>
                      <h2 className="display-title mt-3 text-2xl">{item.productName}</h2>
                      <p className="mt-3 text-sm">
                        {item.finish} ·{' '}
                        {item.productActive && item.variantActive && item.categoryActive
                          ? 'Catálogo ativo'
                          : 'Fora do catálogo ativo'}
                      </p>
                      <StockNumbers item={item} />
                      {item.lowStock && <p className="inventory-low mt-4">Estoque baixo</p>}
                      <span className="text-link mt-4 inline-block">Consultar e ajustar →</span>
                    </a>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice mt-6">Nenhuma variação encontrada para os filtros selecionados.</p>
            )}
            <nav aria-label="Paginação do estoque" className="mt-8 flex items-center justify-center gap-6">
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

function InventoryDetails({ auth, id }: { auth: Auth; id: string }) {
  const session = auth.session!
  const resource = useOrderData<InventoryDetail>(`/api/admin/inventory/${id}`, session.user.id)
  const [direction, setDirection] = useState('IN')
  const [quantity, setQuantity] = useState('1')
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [pending, setPending] = useState<PendingAdjustment | null>(null)
  const [storageError, setStorageError] = useState('')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const submitting = useRef(false)
  useEffect(() => {
    try {
      setPending(readAdjustment(session.user.id, id))
    } catch (error) {
      setStorageError(error instanceof Error ? error.message : 'Armazenamento indisponível.')
    }
  }, [session.user.id, id])
  useEffect(() => {
    if (resource.error?.status === 401 || resource.error?.status === 403) void auth.refresh()
  }, [resource.error, auth.refresh])
  async function confirm(event?: FormEvent) {
    event?.preventDefault()
    if (!resource.data || submitting.current || storageError) return
    const count = Number(quantity)
    if (!pending && (!/^[1-9][0-9]*$/.test(quantity) || count > 1000000 || !reason.trim())) {
      setError('Informe quantidade inteira de 1 a 1000000 e motivo.')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    setNotice('')
    let operation: PendingAdjustment | null = pending
    try {
      operation ??= saveAdjustment(session.user.id, id, direction === 'OUT' ? -count : count, reason)
      setPending(operation)
      let result: StockAdjustment
      if (pending) {
        try {
          result = await orderRequest<StockAdjustment>(`/api/admin/inventory/${id}/adjustments/by-key/${operation.key}`)
        } catch (error) {
          if (!(error instanceof OrderError) || error.code !== 'ADJUSTMENT_NOT_FOUND') throw error
          result = await orderRequest<StockAdjustment>(
            `/api/admin/inventory/${id}/adjustments`,
            postOptions(
              session.csrfToken,
              { stockDelta: operation.stockDelta, reason: operation.reason },
              operation.key,
            ),
          )
        }
      } else {
        try {
          result = await orderRequest<StockAdjustment>(
            `/api/admin/inventory/${id}/adjustments`,
            postOptions(
              session.csrfToken,
              { stockDelta: operation.stockDelta, reason: operation.reason },
              operation.key,
            ),
          )
        } catch (error) {
          if (!(error instanceof OrderError) || error.code !== 'NETWORK_ERROR') throw error
          result = await orderRequest<StockAdjustment>(`/api/admin/inventory/${id}/adjustments/by-key/${operation.key}`)
        }
      }
      clearAdjustment(session.user.id, id)
      setPending(null)
      resource.replace(result.detail)
      setReason('')
      setQuantity('1')
      setNotice(
        result.replayed
          ? 'Ajuste recuperado. Nenhuma movimentação adicional foi criada.'
          : 'Ajuste registrado no estoque e no histórico.',
      )
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Não foi possível confirmar o ajuste.')
      if (error instanceof OrderError) {
        if (error.status === 401 || error.status === 403) void auth.refresh()
        if (['INVALID_STOCK_ADJUSTMENT', 'STOCK_RESERVED', 'STOCK_LIMIT', 'VARIANT_NOT_FOUND'].includes(error.code)) {
          try {
            clearAdjustment(session.user.id, id)
            setPending(null)
          } catch {
            setStorageError('Não foi possível liberar a confirmação local. Verifique o armazenamento do navegador.')
          }
          resource.refresh()
        }
      }
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }
  if (resource.loading)
    return (
      <p className="mt-8" role="status">
        Consultando variação e movimentações…
      </p>
    )
  if (resource.error || !resource.data)
    return (
      <div className="notice mt-8">
        <p role="alert">{resource.error?.message ?? 'Variação indisponível.'}</p>
        <button className="button mt-5" onClick={resource.refresh}>
          Tentar novamente
        </button>
      </div>
    )
  const detail = resource.data
  const item = detail.item
  return (
    <>
      <section className="admin-card mt-8">
        <p className="eyebrow break-words">{item.sku}</p>
        <h2 className="display-title mt-3 text-3xl">{item.productName}</h2>
        <p className="mt-3">{item.finish}</p>
        <StockNumbers item={item} />
        {item.lowStock && <p className="inventory-low mt-5">Estoque baixo: menos de 3 unidades disponíveis.</p>}
        <button className="text-link mt-5 py-2" disabled={busy} onClick={resource.refresh}>
          Atualizar quantidades
        </button>
      </section>
      <section className="admin-card mt-6" aria-labelledby="adjustment-title">
        <h2 id="adjustment-title" className="display-title text-2xl">
          Ajustar estoque físico
        </h2>
        <p className="mt-4 text-sm leading-relaxed text-stone-600">
          Registre entradas ou saídas por conferência, perda ou correção. O ajuste soma ou subtrai unidades do estoque
          atual e preserva as reservas existentes.
        </p>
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
        {notice && (
          <p role="status" className="form-success mt-5">
            {notice}
          </p>
        )}
        {pending ? (
          <div className="notice mt-5">
            <p className="font-semibold">Confirmação pendente</p>
            <p className="mt-3 text-sm">
              {signedQuantity(pending.stockDelta)} unidades · {pending.reason}
            </p>
            <p className="mt-3 text-sm">
              Recupere o resultado antes de iniciar outro ajuste. A mesma confirmação será reutilizada.
            </p>
            <button className="button mt-5" disabled={busy || Boolean(storageError)} onClick={() => void confirm()}>
              {busy ? 'Verificando…' : 'Recuperar ou confirmar ajuste'}
            </button>
          </div>
        ) : (
          <form className="mt-6" onSubmit={(event) => void confirm(event)}>
            <fieldset disabled={busy || Boolean(storageError)} className="grid gap-5 border-0 p-0 sm:grid-cols-2">
              <label className="filter-label">
                Tipo de ajuste
                <select className="field" value={direction} onChange={(event) => setDirection(event.target.value)}>
                  <option value="IN">Entrada de unidades</option>
                  <option value="OUT">Saída de unidades</option>
                </select>
              </label>
              <label className="filter-label">
                Quantidade de unidades
                <input
                  className="field"
                  type="number"
                  required
                  min="1"
                  max="1000000"
                  step="1"
                  value={quantity}
                  onChange={(event) => setQuantity(event.target.value)}
                />
              </label>
              <label className="filter-label sm:col-span-2">
                Motivo do ajuste
                <input
                  className="field"
                  required
                  maxLength={500}
                  value={reason}
                  onChange={(event) => setReason(event.target.value)}
                />
              </label>
              <p className="text-sm sm:col-span-2">
                Operação: {direction === 'OUT' ? 'subtrair' : 'adicionar'} {quantity || '0'} unidades. A quantidade
                final será validada no momento da confirmação.
              </p>
              <button className="button sm:col-span-2" type="submit">
                {busy ? 'Registrando…' : 'Confirmar ajuste'}
              </button>
            </fieldset>
          </form>
        )}
      </section>
      <section className="admin-card mt-6" aria-labelledby="inventory-history">
        <h2 id="inventory-history" className="display-title text-2xl">
          Histórico de estoque
        </h2>
        <p className="mt-3 text-sm text-stone-600">
          Até 50 movimentações mais recentes, da mais nova para a mais antiga.
        </p>
        {detail.history.length ? (
          <ol className="admin-history mt-6">
            {detail.history.map((movement) => (
              <li key={movement.id}>
                <p className="font-semibold">{movementNames[movement.movementType] ?? movement.movementType}</p>
                <p className="mt-3 text-sm">
                  Físico: {signedQuantity(movement.stockDelta)} · Reserva: {signedQuantity(movement.reservedDelta)}
                </p>
                <p className="mt-3 break-words text-sm">{movement.reason}</p>
                <p className="mt-3 text-xs text-stone-600">
                  {orderDate(movement.createdAt)} ·{' '}
                  {movement.actorName ?? (movement.performedBy ? `Usuário #${movement.performedBy}` : 'Sistema')}
                  {movement.orderId ? ` · Pedido #${movement.orderId}` : ''}
                </p>
              </li>
            ))}
          </ol>
        ) : (
          <p className="mt-6">Nenhuma movimentação registrada.</p>
        )}
        {detail.hasMoreHistory && <p className="notice mt-5">Existem movimentações anteriores a esta visualização.</p>}
      </section>
    </>
  )
}

export default function InventoryPanel({ auth, id }: { auth: Auth; id?: string }) {
  const title = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    title.current?.focus()
    window.scrollTo(0, 0)
  }, [id])
  return (
    <main className="shell py-10 md:py-16">
      <a className="text-link" href={id ? '#admin/inventory' : '#admin/orders'}>
        {id ? '← Estoque da loja' : '← Pedidos da loja'}
      </a>
      <p className="eyebrow mt-8">Administração · Estoque</p>
      <h1 ref={title} tabIndex={-1} className="display-title mt-3 text-4xl">
        {id ? 'Movimentações da variação' : 'Estoque da loja'}
      </h1>
      {auth.status !== 'authenticated' ? (
        <AccountGate auth={auth} />
      ) : auth.session.user.role !== 'ADMIN' ? (
        <p role="alert" className="notice mt-8">
          Acesso restrito à administração.
        </p>
      ) : id ? (
        <InventoryDetails key={`${auth.session.user.id}-${id}`} auth={auth} id={id} />
      ) : (
        <InventoryList userId={auth.session.user.id} onDenied={auth.refresh} />
      )}
    </main>
  )
}
