BEGIN;
CREATE TABLE public.password_reset_tokens (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id bigint NOT NULL REFERENCES public.users(id) ON DELETE RESTRICT,
    token_hash varchar(64) NOT NULL,
    requested_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamp with time zone NOT NULL,
    used_at timestamp with time zone,
    invalidated_at timestamp with time zone,
    CONSTRAINT password_reset_tokens_token_hash_key UNIQUE (token_hash),
    CONSTRAINT password_reset_tokens_token_hash_check CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT password_reset_tokens_expiration_check CHECK (expires_at > requested_at),
    CONSTRAINT password_reset_tokens_used_check CHECK (used_at IS NULL OR used_at >= requested_at),
    CONSTRAINT password_reset_tokens_invalidated_check CHECK (invalidated_at IS NULL OR invalidated_at >= requested_at),
    CONSTRAINT password_reset_tokens_single_end_check CHECK (used_at IS NULL OR invalidated_at IS NULL)
);
CREATE INDEX idx_password_reset_tokens_user_requested_at ON public.password_reset_tokens (user_id, requested_at DESC);
GRANT SELECT (id, user_id, token_hash, requested_at, expires_at, used_at, invalidated_at) ON public.password_reset_tokens TO ecommerce_app;
GRANT INSERT (user_id, token_hash, expires_at) ON public.password_reset_tokens TO ecommerce_app;
GRANT UPDATE (used_at, invalidated_at) ON public.password_reset_tokens TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.password_reset_tokens_id_seq TO ecommerce_app;
GRANT UPDATE (password_hash) ON public.users TO ecommerce_app;
COMMIT;
