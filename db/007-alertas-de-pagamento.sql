BEGIN;

CREATE TABLE public.payment_alerts (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind character varying(30) NOT NULL,
    provider_payment_id character varying(40) NOT NULL,
    order_id bigint REFERENCES public.orders(id) ON DELETE RESTRICT,
    custom_order_id bigint REFERENCES public.custom_orders(id) ON DELETE RESTRICT,
    refund_id bigint REFERENCES public.refunds(id) ON DELETE RESTRICT,
    amount numeric(12,2) NOT NULL,
    detail text NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    resolved_at timestamp with time zone,
    resolved_by bigint REFERENCES public.users(id) ON DELETE RESTRICT,
    resolution text,
    CONSTRAINT payment_alerts_kind_check
        CHECK (((kind)::text = ANY ((ARRAY['AMOUNT_MISMATCH'::character varying, 'ORDER_CLOSED'::character varying, 'DUPLICATE_PAYMENT'::character varying, 'UNSUPPORTED_PAYMENT'::character varying, 'PAYMENT_REVERSED'::character varying, 'REFUND_DECLINED'::character varying])::text[]))),
    CONSTRAINT payment_alerts_target_check CHECK (((order_id IS NULL) <> (custom_order_id IS NULL))),
    CONSTRAINT payment_alerts_refund_check CHECK ((((kind)::text = 'REFUND_DECLINED'::text) = (refund_id IS NOT NULL))),
    CONSTRAINT payment_alerts_amount_check CHECK ((amount >= (0)::numeric)),
    CONSTRAINT payment_alerts_detail_check CHECK ((length(TRIM(BOTH FROM detail)) > 0)),
    CONSTRAINT payment_alerts_resolution_check
        CHECK ((((resolved_at IS NULL) AND (resolved_by IS NULL) AND (resolution IS NULL)) OR ((resolved_at IS NOT NULL) AND (resolved_by IS NOT NULL) AND (length(TRIM(BOTH FROM resolution)) > 0)))),
    CONSTRAINT payment_alerts_unique UNIQUE NULLS NOT DISTINCT (kind, provider_payment_id, refund_id)
);

CREATE INDEX idx_payment_alerts_open ON public.payment_alerts USING btree (created_at DESC) WHERE (resolved_at IS NULL);

GRANT SELECT ON TABLE public.payment_alerts TO ecommerce_app;
GRANT INSERT(kind), INSERT(provider_payment_id), INSERT(order_id), INSERT(custom_order_id), INSERT(refund_id), INSERT(amount), INSERT(detail) ON TABLE public.payment_alerts TO ecommerce_app;
GRANT UPDATE(resolved_at), UPDATE(resolved_by), UPDATE(resolution) ON TABLE public.payment_alerts TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (7, 'alertas de pagamento');

COMMIT;
