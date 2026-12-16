BEGIN;

INSERT INTO public.categories (name, slug, is_active)
VALUES ('Molduras', 'molduras', true);

INSERT INTO public.products (category_id, name, slug, description, material, is_featured, is_active)
SELECT id, 'Moldura Clássica', 'moldura-classica', 'Moldura de madeira com acabamento acetinado.', 'Madeira', true, true
FROM public.categories WHERE slug = 'molduras';

INSERT INTO public.product_variants
    (product_id, sku, width_cm, height_cm, measurement_reference, finish, price, stock_quantity, reserved_quantity, is_active)
SELECT id, 'CLASSICA-20X30', 20, 30, 'INTERNAL', 'Natural', 89.90, 5, 0, true
FROM public.products WHERE slug = 'moldura-classica';

COMMIT;
