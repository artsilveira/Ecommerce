BEGIN;

ALTER TABLE public.refunds
    ADD COLUMN provider character varying(20) DEFAULT 'SIMULATED' NOT NULL,
    ADD COLUMN provider_refund_id character varying(40),
    ADD COLUMN attempts integer DEFAULT 0 NOT NULL,
    ADD COLUMN last_error character varying(200),
    ADD COLUMN next_attempt_at timestamp with time zone,
    ADD COLUMN updated_at timestamp with time zone;

ALTER TABLE public.refunds DROP CONSTRAINT refunds_status_check;
ALTER TABLE public.refunds DROP CONSTRAINT refunds_failure_check;
ALTER TABLE public.refunds
    ADD CONSTRAINT refunds_status_check
        CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'DECLINED'::character varying])::text[]))),
    ADD CONSTRAINT refunds_failure_check
        CHECK ((((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying])::text[])) AND (failure_code IS NULL)) OR (((status)::text = 'DECLINED'::text) AND (failure_code IS NOT NULL) AND (length(TRIM(BOTH FROM failure_code)) > 0))),
    ADD CONSTRAINT refunds_provider_check
        CHECK (((provider)::text = ANY ((ARRAY['SIMULATED'::character varying, 'MERCADO_PAGO'::character varying])::text[]))),
    ADD CONSTRAINT refunds_pending_check
        CHECK ((((status)::text <> 'PENDING'::text) OR (((provider)::text = 'MERCADO_PAGO'::text) AND (next_attempt_at IS NOT NULL)))),
    ADD CONSTRAINT refunds_attempts_check CHECK ((attempts >= 0));

DROP INDEX public.idx_refunds_one_approved_payment_attempt;
DROP INDEX public.idx_refunds_one_approved_custom_order_payment;
CREATE UNIQUE INDEX idx_refunds_one_active_payment_attempt ON public.refunds USING btree (payment_attempt_id) WHERE ((payment_attempt_id IS NOT NULL) AND ((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying])::text[])));
CREATE UNIQUE INDEX idx_refunds_one_active_custom_order_payment ON public.refunds USING btree (custom_order_payment_id) WHERE ((custom_order_payment_id IS NOT NULL) AND ((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying])::text[])));
CREATE INDEX idx_refunds_pending ON public.refunds USING btree (next_attempt_at) WHERE ((status)::text = 'PENDING'::text);

GRANT INSERT(provider), INSERT(next_attempt_at) ON TABLE public.refunds TO ecommerce_app;
GRANT UPDATE(status), UPDATE(failure_code), UPDATE(provider_refund_id), UPDATE(attempts), UPDATE(last_error), UPDATE(next_attempt_at), UPDATE(updated_at) ON TABLE public.refunds TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (6, 'estorno pelo mercado pago');

COMMIT;
