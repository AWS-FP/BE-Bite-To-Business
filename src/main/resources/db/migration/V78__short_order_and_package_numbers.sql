-- Keep UUID primary keys and payment references intact. Only replace legacy display numbers.
CREATE FUNCTION public.assign_shopping_number() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    prefix text := TG_ARGV[0];
    digits text := upper(replace(NEW.id::text, '-', ''));
    width integer := 8;
    candidate text;
    taken boolean;
BEGIN
    -- Keep imported numbers. Also accept the old backend's explicit ORD-UUID / PKG-UUID.
    IF prefix = 'ORD-' THEN
        IF NEW.order_number IS NOT NULL AND NEW.order_number <> prefix || NEW.id::text THEN
            RETURN NEW;
        END IF;
    ELSE
        IF NEW.package_number IS NOT NULL AND NEW.package_number <> prefix || NEW.id::text THEN
            RETURN NEW;
        END IF;
    END IF;

    -- Extend only the new reference on collision. Existing UNIQUE constraints stay in place.
    LOOP
        candidate := prefix || right(digits, width);
        IF prefix = 'ORD-' THEN
            SELECT EXISTS (SELECT 1 FROM public.orders WHERE order_number = candidate) INTO taken;
        ELSE
            SELECT EXISTS (SELECT 1 FROM public.order_packages WHERE package_number = candidate) INTO taken;
        END IF;
        EXIT WHEN NOT taken;
        IF width = 32 THEN
            RAISE EXCEPTION 'No available reference for %', NEW.id;
        END IF;
        width := width + 4;
    END LOOP;

    IF prefix = 'ORD-' THEN
        NEW.order_number := candidate;
    ELSE
        NEW.package_number := candidate;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER assign_order_number BEFORE INSERT OR UPDATE OF order_number ON public.orders
    FOR EACH ROW EXECUTE FUNCTION public.assign_shopping_number('ORD-');
CREATE TRIGGER assign_package_number BEFORE INSERT OR UPDATE OF package_number ON public.order_packages
    FOR EACH ROW EXECUTE FUNCTION public.assign_shopping_number('PKG-');

-- BEFORE triggers fill the values before NOT NULL is checked.
UPDATE public.orders SET order_number = NULL WHERE order_number = 'ORD-' || id::text;
UPDATE public.order_packages SET package_number = NULL WHERE package_number = 'PKG-' || id::text;
