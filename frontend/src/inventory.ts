export interface InventoryItem {
  variantId: number
  productId: number
  productName: string
  sku: string
  finish: string
  price: number
  productActive: boolean
  variantActive: boolean
  categoryActive: boolean
  stockQuantity: number
  reservedQuantity: number
  availableQuantity: number
  lowStock: boolean
}
export interface InventoryPage {
  items: InventoryItem[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface StockMovement {
  id: number
  orderId?: number
  performedBy?: number
  actorName?: string
  movementType: string
  stockDelta: number
  reservedDelta: number
  reason: string
  createdAt: string
}
export interface InventoryDetail {
  item: InventoryItem
  history: StockMovement[]
  hasMoreHistory: boolean
}
export interface StockAdjustment {
  detail: InventoryDetail
  replayed: boolean
}
export interface PendingAdjustment {
  key: string
  stockDelta: number
  reason: string
}
const name = (userId: number, variantId: string) => `casa.inventory.adjustment.${userId}.${variantId}`
export function readAdjustment(userId: number, variantId: string): PendingAdjustment | null {
  try {
    const raw = sessionStorage.getItem(name(userId, variantId))
    if (!raw) return null
    const item = JSON.parse(raw) as Partial<PendingAdjustment>
    if (
      typeof item.key !== 'string' ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(item.key) ||
      !Number.isInteger(item.stockDelta) ||
      !item.stockDelta ||
      Math.abs(item.stockDelta) > 1000000 ||
      typeof item.reason !== 'string' ||
      !item.reason.trim() ||
      item.reason.length > 500
    )
      throw new Error()
    return item as PendingAdjustment
  } catch {
    throw new Error(
      'Não foi possível recuperar a confirmação de estoque. Verifique o armazenamento temporário do navegador.',
    )
  }
}
export function saveAdjustment(userId: number, variantId: string, stockDelta: number, reason: string) {
  const pending = { key: crypto.randomUUID(), stockDelta, reason: reason.trim() }
  try {
    sessionStorage.setItem(name(userId, variantId), JSON.stringify(pending))
  } catch {
    throw new Error('Permita o armazenamento temporário do navegador antes de confirmar o ajuste.')
  }
  return pending
}
export function clearAdjustment(userId: number, variantId: string) {
  sessionStorage.removeItem(name(userId, variantId))
}
export const movementNames: Record<string, string> = {
  INITIAL_STOCK: 'Estoque inicial',
  RESTOCK: 'Reposição',
  RESERVATION: 'Reserva',
  RESERVATION_RELEASE: 'Liberação de reserva',
  SALE: 'Venda',
  RETURN: 'Devolução',
  ADJUSTMENT: 'Ajuste administrativo',
  COUNTER_SALE: 'Venda de balcão',
}
export const signedQuantity = (value: number) => (value > 0 ? `+${value}` : String(value))
