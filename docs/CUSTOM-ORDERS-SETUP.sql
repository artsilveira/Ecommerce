-- pgAdmin: executar em casa_das_molduras com conexão de proprietário, antes de reiniciar Application.
-- Aprovação de propostas e criação de encomendas (RF10).
-- custom_orders e custom_order_history já existem (inspeção de 15/12/2026, nenhuma linha em custom_orders).
-- Este script apenas completa custom_orders com a confirmação idempotente e a regra de sinal/saldo
-- e concede os privilégios de runtime. Transacional: qualquer falha desfaz o script inteiro.
BEGIN;

ALTER TABLE public.custom_orders
    ADD COLUMN idempotency_key uuid,
    ADD COLUMN request_hash varchar(64),
    ADD CONSTRAINT custom_orders_idempotency_key_key UNIQUE (idempotency_key),
    ADD CONSTRAINT custom_orders_request_hash_check CHECK (request_hash IS NULL OR length(request_hash) = 64),
    ADD CONSTRAINT custom_orders_amounts_check CHECK (
        (deposit_amount IS NULL AND balance_amount IS NULL)
        OR (deposit_amount > 0 AND balance_amount >= 0 AND deposit_amount + balance_amount = total));
CREATE INDEX IF NOT EXISTS idx_custom_orders_status ON public.custom_orders (status, id DESC);
CREATE INDEX IF NOT EXISTS idx_custom_order_history_order ON public.custom_order_history (custom_order_id, created_at);

-- Privilégios do papel de runtime: leitura, criação e histórico. Sem UPDATE, DELETE ou DDL.
GRANT SELECT ON TABLE public.custom_orders, public.custom_order_history TO ecommerce_app;
GRANT INSERT (quote_id, quote_revision_id, fulfillment_method, recipient_name, delivery_zone, delivery_address,
    production_price, production_days, shipping_fee, total, deposit_percentage, deposit_amount, balance_amount,
    idempotency_key, request_hash)
    ON TABLE public.custom_orders TO ecommerce_app;
GRANT INSERT (custom_order_id, performed_by, previous_status, new_status, reason, operation_key)
    ON TABLE public.custom_order_history TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.custom_orders_id_seq, public.custom_order_history_id_seq TO ecommerce_app;

COMMIT;
