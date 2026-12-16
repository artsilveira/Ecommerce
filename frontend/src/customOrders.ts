import type { Refund } from './support'
export type Fulfillment = 'PICKUP' | 'DELIVERY'
export type Zone = 'CENTRAL' | 'NEIGHBORHOODS'
export interface ApprovalRequest {
  revisionNumber: number
  fulfillmentMethod: Fulfillment
  recipientName: string
  deliveryZone: Zone | null
  deliveryAddress: string | null
}
export interface ApprovalReview extends ApprovalRequest {
  quoteId: number
  productionPrice: number
  productionDays: number
  shippingFee: number
  total: number
  depositPercentage: number
  depositAmount: number
  balanceAmount: number
  validUntil: string
  reviewHash: string
}
export interface CustomOrderPayment {
  id: number
  customOrderId: number
  installment: 'DEPOSIT' | 'BALANCE'
  paymentMethod: 'PIX' | 'CARD' | 'WALLET'
  status: 'APPROVED' | 'DECLINED'
  amount: number
  failureCode?: string
  createdAt: string
  provider: 'SIMULATED' | 'MERCADO_PAGO'
}
export interface CustomOrderHistory {
  previousStatus?: string
  newStatus: string
  reason: string
  performedBy?: string
  createdAt: string
}
export interface CustomOrder {
  id: number
  quoteId: number
  revisionNumber: number
  status: string
  productType: string
  specifications: string
  fulfillmentMethod: Fulfillment
  recipientName: string
  deliveryZone?: Zone
  deliveryAddress?: string
  productionPrice: number
  productionDays: number
  shippingFee: number
  total: number
  depositPercentage: number
  depositAmount: number
  balanceAmount: number
  createdAt: string
  productionStartedAt?: string
  expectedReadyDate?: string
  customer?: { id: number; name: string; email: string }
  history: CustomOrderHistory[]
  payments: CustomOrderPayment[]
  allowedTransitions?: string[]
  refunds?: Refund[]
}
export interface CustomOrderPage {
  items: CustomOrder[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface Approval {
  order: CustomOrder
  replayed: boolean
}
export interface PendingApproval {
  key: string
  request: ApprovalRequest
  reviewHash: string
}
export const customOrderStatus: Record<string, string> = {
  AWAITING_DEPOSIT: 'Aguardando sinal',
  IN_PRODUCTION: 'Em produção',
  AWAITING_BALANCE: 'Aguardando saldo',
  READY_FOR_PICKUP: 'Pronto para retirada',
  READY_FOR_DELIVERY: 'Pronto para entrega',
  OUT_FOR_DELIVERY: 'Em entrega',
  COMPLETED: 'Concluída',
  CANCELLED: 'Cancelada',
}
export const zoneNames: Record<Zone, string> = { CENTRAL: 'Centro', NEIGHBORHOODS: 'Bairros' }
const storageKey = (userId: number, quoteId: string) => `casa.approval.pending.${userId}.${quoteId}`
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export function readPendingApproval(userId: number, quoteId: string): PendingApproval | null {
  try {
    const raw = sessionStorage.getItem(storageKey(userId, quoteId))
    if (!raw) return null
    const value = JSON.parse(raw) as Partial<PendingApproval>
    const request = value?.request
    if (
      !value ||
      typeof value.key !== 'string' ||
      !uuid.test(value.key) ||
      typeof value.reviewHash !== 'string' ||
      !/^[0-9a-f]{64}$/.test(value.reviewHash) ||
      !request ||
      !Number.isInteger(request.revisionNumber) ||
      request.revisionNumber < 1 ||
      typeof request.recipientName !== 'string' ||
      !request.recipientName.trim() ||
      request.recipientName.length > 150 ||
      !(request.fulfillmentMethod === 'PICKUP'
        ? request.deliveryZone === null && request.deliveryAddress === null
        : request.fulfillmentMethod === 'DELIVERY' &&
          (request.deliveryZone === 'CENTRAL' || request.deliveryZone === 'NEIGHBORHOODS') &&
          typeof request.deliveryAddress === 'string' &&
          Boolean(request.deliveryAddress.trim()) &&
          request.deliveryAddress.length <= 1000)
    )
      throw new Error()
    return {
      key: value.key,
      reviewHash: value.reviewHash,
      request: {
        revisionNumber: request.revisionNumber,
        fulfillmentMethod: request.fulfillmentMethod,
        recipientName: request.recipientName,
        deliveryZone: request.deliveryZone,
        deliveryAddress: request.deliveryAddress,
      },
    }
  } catch {
    throw new Error(
      'Não foi possível recuperar a confirmação da aprovação. Verifique o armazenamento temporário do navegador.',
    )
  }
}
export function savePendingApproval(
  userId: number,
  quoteId: string,
  request: ApprovalRequest,
  reviewHash: string,
): PendingApproval {
  const pending = { key: crypto.randomUUID(), request, reviewHash }
  try {
    sessionStorage.setItem(storageKey(userId, quoteId), JSON.stringify(pending))
  } catch {
    throw new Error('Permita o armazenamento temporário do navegador antes de aprovar a proposta.')
  }
  return pending
}
export function clearPendingApproval(userId: number, quoteId: string) {
  sessionStorage.removeItem(storageKey(userId, quoteId))
}
export interface CustomOrderPaymentSubmission {
  payment: CustomOrderPayment
  order: CustomOrder
  replayed: boolean
}
export interface CustomOrderTransition {
  order: CustomOrder
  replayed: boolean
}
export function operationKey(kind: 'payment' | 'transition', userId: number, orderId: number) {
  const name = `casa.custom-order.${kind}.${userId}.${orderId}`
  try {
    let key = sessionStorage.getItem(name)
    if (!key || !uuid.test(key)) {
      key = crypto.randomUUID()
      sessionStorage.setItem(name, key)
    }
    return key
  } catch {
    throw new Error('Permita o armazenamento temporário do navegador para continuar com proteção contra duplicidade.')
  }
}
export function clearOperationKey(kind: 'payment' | 'transition', userId: number, orderId: number) {
  try {
    sessionStorage.removeItem(`casa.custom-order.${kind}.${userId}.${orderId}`)
  } catch {
    return
  }
}
export const readyDate = (value: string) =>
  new Intl.DateTimeFormat('pt-BR', { dateStyle: 'long', timeZone: 'UTC' }).format(new Date(`${value}T12:00:00Z`))
