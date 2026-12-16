import type { Order } from './orders'
import type { Refund } from './support'

export interface AdminOrderSummary {
  id: number
  status: string
  fulfillmentMethod: string
  recipientName: string
  customerName: string
  customerEmail: string
  total: number
  createdAt: string
}
export interface AdminOrderPage {
  items: AdminOrderSummary[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface OrderHistory {
  id: number
  performedBy?: number
  actorName?: string
  previousStatus?: string
  newStatus: string
  reason: string
  createdAt: string
}
export interface AdminOrderDetail {
  order: Order
  customer: { id: number; name: string; email: string }
  history: OrderHistory[]
  allowedTransitions: string[]
  refunds?: Refund[]
}
export interface AdminTransition {
  detail: AdminOrderDetail
  replayed: boolean
}
const storageName = (userId: number, orderId: number) => `casa.admin.transition.${userId}.${orderId}`
export function transitionKey(userId: number, orderId: number) {
  try {
    const name = storageName(userId, orderId)
    let key = sessionStorage.getItem(name)
    if (!key || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(key)) {
      key = crypto.randomUUID()
      sessionStorage.setItem(name, key)
    }
    return key
  } catch {
    throw new Error(
      'Permita o armazenamento temporário do navegador para registrar a etapa com proteção contra duplicidade.',
    )
  }
}
export function clearTransitionKey(userId: number, orderId: number) {
  try {
    sessionStorage.removeItem(storageName(userId, orderId))
  } catch {}
}
