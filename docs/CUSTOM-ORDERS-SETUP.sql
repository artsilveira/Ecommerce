-- pgAdmin: executar em casa_das_molduras com conexão de proprietário, antes de reiniciar Application.
-- Aprovação de propostas e criação de encomendas (RF10). Cria custom_orders e custom_order_history.
-- Pré-condição: quote_revisions possui UNIQUE (quote_id, id), confirmado na inspeção de 15/12/2026.
-- Transacional: qualquer falha desfaz o script inteiro. Não altera registros existentes.
BEGIN;

CREATE TABLE public.custom_orders (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    quote_id bigint NOT NULL,
    quote_revision_id bigint NOT NULL,
    user_id bigint NOT NULL REFERENCES public.users(id) ON DELETE RESTRICT,
    status varchar(30) NOT NULL DEFAULT 'AWAITING_DEPOSIT',
    fulfillment_method varchar(20) NOT NULL,
    recipient_name varchar(150) NOT NULL,
    delivery_zone varchar(30),
    delivery_address text,
    production_price numeric(12,2) NOT NULL,
    production_days integer NOT NULL,
    shipping_fee numeric(12,2) NOT NULL DEFAULT 0,
    total numeric(12,2) NOT NULL,
    deposit_percentage numeric(5,2) NOT NULL,
    deposit_amount numeric(12,2) NOT NULL,
    balance_amount numeric(12,2) NOT NULL,
    idempotency_key uuid NOT NULL,
    request_hash varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT custom_orders_quote_unique UNIQUE (quote_id),
    CONSTRAINT custom_orders_revision_unique UNIQUE (quote_revision_id),
    CONSTRAINT custom_orders_user_idempotency_key UNIQUE (user_id, idempotency_key),
    CONSTRAINT custom_orders_revision_fk FOREIGN KEY (quote_id, quote_revision_id)
        REFERENCES public.quote_revisions(quote_id, id) ON DELETE RESTRICT,
    CONSTRAINT custom_orders_status_check CHECK (status IN ('AWAITING_DEPOSIT', 'IN_PRODUCTION', 'AWAITING_BALANCE',
        'READY_FOR_PICKUP', 'READY_FOR_DELIVERY', 'OUT_FOR_DELIVERY', 'COMPLETED', 'CANCELLED')),
    CONSTRAINT custom_orders_fulfillment_check CHECK (
        (fulfillment_method = 'PICKUP' AND delivery_zone IS NULL AND delivery_address IS NULL AND shipping_fee = 0)
        OR (fulfillment_method = 'DELIVERY' AND delivery_zone IN ('CENTRAL', 'NEIGHBORHOODS')
            AND delivery_address IS NOT NULL AND length(trim(delivery_address)) > 0)),
    CONSTRAINT custom_orders_recipient_check CHECK (length(trim(recipient_name)) > 0),
    CONSTRAINT custom_orders_production_check CHECK (production_price > 0 AND production_days > 0 AND shipping_fee >= 0),
    CONSTRAINT custom_orders_total_check CHECK (total = production_price + shipping_fee),
    CONSTRAINT custom_orders_deposit_check CHECK (deposit_percentage > 0 AND deposit_percentage <= 100
        AND deposit_amount > 0 AND balance_amount >= 0 AND deposit_amount + balance_amount = total),
    CONSTRAINT custom_orders_request_hash_check CHECK (length(request_hash) = 64)
);
CREATE INDEX idx_custom_orders_user_id ON public.custom_orders (user_id, id DESC);
CREATE INDEX idx_custom_orders_status ON public.custom_orders (status, id DESC);

CREATE TABLE public.custom_order_history (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    custom_order_id bigint NOT NULL REFERENCES public.custom_orders(id) ON DELETE RESTRICT,
    performed_by bigint REFERENCES public.users(id) ON DELETE RESTRICT,
    previous_status varchar(30),
    new_status varchar(30) NOT NULL,
    reason text NOT NULL,
    operation_key uuid NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT custom_order_history_reason_check CHECK (length(trim(reason)) > 0),
    CONSTRAINT custom_order_history_transition_check CHECK (
        (previous_status IS NULL AND new_status = 'AWAITING_DEPOSIT')
        OR (previous_status IS NOT NULL AND previous_status <> new_status))
);
CREATE INDEX idx_custom_order_history_order ON public.custom_order_history (custom_order_id, created_at);

-- Privilégios do papel de runtime: leitura, criação e histórico. Sem UPDATE, DELETE ou DDL.
GRANT SELECT ON TABLE public.custom_orders, public.custom_order_history TO ecommerce_app;
GRANT INSERT (quote_id, quote_revision_id, user_id, fulfillment_method, recipient_name, delivery_zone, delivery_address,
    production_price, production_days, shipping_fee, total, deposit_percentage, deposit_amount, balance_amount,
    idempotency_key, request_hash)
    ON TABLE public.custom_orders TO ecommerce_app;
GRANT INSERT (custom_order_id, performed_by, previous_status, new_status, reason, operation_key)
    ON TABLE public.custom_order_history TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.custom_orders_id_seq, public.custom_order_history_id_seq TO ecommerce_app;

COMMIT;
