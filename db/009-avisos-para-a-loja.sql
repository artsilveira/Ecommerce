BEGIN;

CREATE TABLE public.store_notifications (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind character varying(30) NOT NULL,
    reference_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    sent_at timestamp with time zone,
    attempts integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT store_notifications_kind_check
        CHECK (((kind)::text = ANY ((ARRAY['ORDER_PAID'::character varying, 'CUSTOM_ORDER_PAYMENT'::character varying, 'QUOTE'::character varying, 'SUPPORT_REQUEST'::character varying])::text[]))),
    CONSTRAINT store_notifications_attempts_check CHECK ((attempts >= 0)),
    CONSTRAINT store_notifications_sent_check CHECK (((sent_at IS NULL) OR (sent_at >= created_at))),
    CONSTRAINT store_notifications_unique UNIQUE (kind, reference_id)
);

CREATE INDEX idx_store_notifications_pending ON public.store_notifications USING btree (next_attempt_at) WHERE (sent_at IS NULL);

INSERT INTO public.store_notifications (kind, reference_id, sent_at)
SELECT DISTINCT 'ORDER_PAID', order_id, CURRENT_TIMESTAMP FROM public.payment_attempts WHERE status = 'APPROVED';

INSERT INTO public.store_notifications (kind, reference_id, sent_at)
SELECT 'CUSTOM_ORDER_PAYMENT', id, CURRENT_TIMESTAMP FROM public.custom_order_payments WHERE status = 'APPROVED';

INSERT INTO public.store_notifications (kind, reference_id, sent_at)
SELECT 'QUOTE', id, CURRENT_TIMESTAMP FROM public.quotes;

INSERT INTO public.store_notifications (kind, reference_id, sent_at)
SELECT 'SUPPORT_REQUEST', id, CURRENT_TIMESTAMP FROM public.support_requests;

GRANT SELECT, DELETE ON TABLE public.store_notifications TO ecommerce_app;
GRANT INSERT(kind), INSERT(reference_id) ON TABLE public.store_notifications TO ecommerce_app;
GRANT UPDATE(sent_at), UPDATE(attempts), UPDATE(next_attempt_at) ON TABLE public.store_notifications TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (9, 'avisos para a loja');

COMMIT;
