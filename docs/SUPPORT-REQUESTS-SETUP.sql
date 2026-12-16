BEGIN;

ALTER TABLE public.support_requests
    ADD COLUMN IF NOT EXISTS idempotency_key uuid,
    ADD COLUMN IF NOT EXISTS request_hash varchar(64),
    ADD COLUMN IF NOT EXISTS decision_key uuid,
    ADD COLUMN IF NOT EXISTS decision_hash varchar(64);

CREATE UNIQUE INDEX IF NOT EXISTS idx_support_requests_user_idempotency_key
    ON public.support_requests (user_id, idempotency_key);
CREATE UNIQUE INDEX IF NOT EXISTS idx_support_requests_decision_key
    ON public.support_requests (decision_key);
CREATE UNIQUE INDEX IF NOT EXISTS idx_support_requests_one_open_order
    ON public.support_requests (order_id) WHERE order_id IS NOT NULL AND status IN ('OPEN', 'UNDER_REVIEW');
CREATE UNIQUE INDEX IF NOT EXISTS idx_support_requests_one_open_custom_order
    ON public.support_requests (custom_order_id) WHERE custom_order_id IS NOT NULL AND status IN ('OPEN', 'UNDER_REVIEW');
CREATE UNIQUE INDEX IF NOT EXISTS idx_refunds_one_approved_payment_attempt
    ON public.refunds (payment_attempt_id) WHERE payment_attempt_id IS NOT NULL AND status = 'APPROVED';
CREATE UNIQUE INDEX IF NOT EXISTS idx_refunds_one_approved_custom_order_payment
    ON public.refunds (custom_order_payment_id) WHERE custom_order_payment_id IS NOT NULL AND status = 'APPROVED';

GRANT SELECT ON TABLE public.support_requests, public.refunds TO ecommerce_app;
GRANT INSERT (user_id, order_id, custom_order_id, request_type, description, idempotency_key, request_hash)
    ON TABLE public.support_requests TO ecommerce_app;
GRANT UPDATE (status, resolution, resolved_by, resolved_at, decision_key, decision_hash)
    ON TABLE public.support_requests TO ecommerce_app;
GRANT INSERT (payment_attempt_id, custom_order_payment_id, support_request_id, amount, status, failure_code, performed_by, reason, idempotency_key, request_hash)
    ON TABLE public.refunds TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.support_requests_id_seq, public.refunds_id_seq TO ecommerce_app;
REVOKE INSERT (deposit_amount, balance_amount) ON TABLE public.custom_orders FROM ecommerce_app;

COMMIT;
