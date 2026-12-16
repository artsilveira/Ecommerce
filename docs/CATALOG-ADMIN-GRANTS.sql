BEGIN;
GRANT INSERT (name, slug, is_active), UPDATE (name, slug, is_active) ON public.categories TO ecommerce_app;
GRANT INSERT (category_id, name, slug, description, material, is_featured, is_active), UPDATE (category_id, name, slug, description, material, is_featured, is_active) ON public.products TO ecommerce_app;
GRANT INSERT (product_id, sku, width_cm, height_cm, measurement_reference, finish, price, is_active), UPDATE (width_cm, height_cm, measurement_reference, finish, price, is_active) ON public.product_variants TO ecommerce_app;
GRANT INSERT (product_id, image_url, alt_text, display_order), UPDATE (display_order), DELETE ON public.product_images TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.categories_id_seq, public.products_id_seq, public.product_variants_id_seq, public.product_images_id_seq TO ecommerce_app;
COMMIT;
