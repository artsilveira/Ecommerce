BEGIN;

ALTER TABLE public.users ADD COLUMN email_verified_at timestamp with time zone;

UPDATE public.users SET email_verified_at = created_at;

ALTER TABLE public.users
    ADD CONSTRAINT users_email_verified_check CHECK (((email_verified_at IS NULL) OR (email_verified_at >= created_at)));

GRANT SELECT(email_verified_at), UPDATE(email_verified_at) ON TABLE public.users TO ecommerce_app;

CREATE TABLE public.email_verification_tokens (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id bigint NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    token_hash character varying(64) NOT NULL,
    requested_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    used_at timestamp with time zone,
    invalidated_at timestamp with time zone,
    CONSTRAINT email_verification_tokens_token_hash_key UNIQUE (token_hash),
    CONSTRAINT email_verification_tokens_token_hash_check CHECK (((token_hash)::text ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT email_verification_tokens_expiration_check CHECK ((expires_at > requested_at)),
    CONSTRAINT email_verification_tokens_used_check CHECK (((used_at IS NULL) OR (used_at >= requested_at))),
    CONSTRAINT email_verification_tokens_invalidated_check CHECK (((invalidated_at IS NULL) OR (invalidated_at >= requested_at))),
    CONSTRAINT email_verification_tokens_single_end_check CHECK (((used_at IS NULL) OR (invalidated_at IS NULL)))
);

CREATE INDEX idx_email_verification_tokens_user ON public.email_verification_tokens USING btree (user_id, requested_at);

GRANT SELECT, DELETE ON TABLE public.email_verification_tokens TO ecommerce_app;
GRANT INSERT(user_id), INSERT(token_hash), INSERT(expires_at) ON TABLE public.email_verification_tokens TO ecommerce_app;
GRANT UPDATE(used_at), UPDATE(invalidated_at) ON TABLE public.email_verification_tokens TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (8, 'confirmação de email');

COMMIT;
