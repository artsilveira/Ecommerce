BEGIN;

CREATE UNIQUE INDEX IF NOT EXISTS idx_custom_order_payments_one_approval
    ON public.custom_order_payments (custom_order_id, installment_type) WHERE status = 'APPROVED';
CREATE INDEX IF NOT EXISTS idx_custom_order_payments_order_created_at
    ON public.custom_order_payments (custom_order_id, created_at DESC);

GRANT SELECT ON TABLE public.custom_order_payments TO ecommerce_app;
GRANT INSERT (custom_order_id, installment_type, payment_method, status, amount, idempotency_key, request_hash, failure_code)
    ON TABLE public.custom_order_payments TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.custom_order_payments_id_seq TO ecommerce_app;
GRANT UPDATE (status, production_started_at) ON TABLE public.custom_orders TO ecommerce_app;

COMMIT;
