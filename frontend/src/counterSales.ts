export interface CounterSaleLine {
  variantId: number
  productName: string
  sku: string
  finish: string
  widthCm: number
  heightCm: number
  measurementReference: string
  quantity: number
  unitPrice: number
  lineTotal: number
  availableNow: number
  lowStock: boolean
}
export interface CounterSale {
  id: number
  performedBy: number
  performerName: string
  customerName?: string
  paymentMethod: string
  total: number
  notes?: string
  createdAt: string
  items: CounterSaleLine[]
}
export interface CounterSaleSummary {
  id: number
  createdAt: string
  performerName: string
  customerName?: string
  paymentMethod: string
  total: number
  itemCount: number
  unitCount: number
}
export interface CounterSalePage {
  items: CounterSaleSummary[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface CounterSaleResult {
  sale: CounterSale
  replayed: boolean
}
export interface CounterSaleBody {
  items: { variantId: number; quantity: number }[]
  paymentMethod: string
  customerName: string | null
  notes: string | null
  expectedTotal: number
}
export interface PendingCounterSale {
  key: string
  body: CounterSaleBody
}
export const paymentNames: Record<string, string> = { CASH: 'Dinheiro', PIX: 'Pix', CARD: 'Cartão' }
const name = (userId: number) => `casa.counter-sale.${userId}`
export function readPendingSale(userId: number): PendingCounterSale | null {
  try {
    const raw = sessionStorage.getItem(name(userId))
    if (!raw) return null
    const pending = JSON.parse(raw) as PendingCounterSale
    if (
      !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(pending.key) ||
      !Array.isArray(pending.body?.items) ||
      !pending.body.items.length
    )
      throw new Error()
    return pending
  } catch {
    throw new Error('Não foi possível recuperar a venda pendente. Verifique o armazenamento temporário do navegador.')
  }
}
export function savePendingSale(userId: number, body: CounterSaleBody) {
  const pending = { key: crypto.randomUUID(), body }
  try {
    sessionStorage.setItem(name(userId), JSON.stringify(pending))
  } catch {
    throw new Error('Permita o armazenamento temporário do navegador antes de confirmar a venda.')
  }
  return pending
}
export function clearPendingSale(userId: number) {
  try {
    sessionStorage.removeItem(name(userId))
  } catch {}
}
