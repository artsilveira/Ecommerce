export interface PaymentAlert {
  id: number
  kind: string
  providerPaymentId: string
  orderId?: number
  customOrderId?: number
  refundId?: number
  amount: number
  detail: string
  createdAt: string
  resolvedAt?: string
  resolvedBy?: string
  resolution?: string
}
export const alertKinds: Record<string, string> = {
  AMOUNT_MISMATCH: 'Valor diferente do esperado',
  ORDER_CLOSED: 'Pago depois do cancelamento',
  DUPLICATE_PAYMENT: 'Pagamento em duplicidade',
  UNSUPPORTED_PAYMENT: 'Pagamento que a loja não registra',
  PAYMENT_REVERSED: 'Estorno ou contestação fora da loja',
  REFUND_DECLINED: 'Estorno automático recusado',
}
