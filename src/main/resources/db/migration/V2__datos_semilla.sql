-- ============================================================
--  V2__datos_semilla.sql (Idempotente)
--  Inventario inicial limpio del sandbox:
--    - 5 yogures a $3.000 (Lácteos, vencen mañana)
--    - 4 panes a $2.000   (Panadería, vencen en 10 días)
--    - 2 jugos a $4.000   (Bebidas, vencen en 30 días)
--  Sin ventas pre-insertadas para permitir la prueba en vivo.
-- ============================================================

-- Categorías
INSERT INTO categorias (id, nombre) VALUES
    (1, 'Lácteos'),
    (2, 'Panadería'),
    (3, 'Bebidas')
ON CONFLICT (id) DO NOTHING;

-- Productos
INSERT INTO productos (id, nombre, precio, categoria_id) VALUES
    (1, 'Yogur Natural 200g',  3000.00, 1),
    (2, 'Pan Tajado 500g',     2000.00, 2),
    (3, 'Jugo de Naranja 1L',  4000.00, 3)
ON CONFLICT (id) DO NOTHING;

-- Lotes iniciales del sandbox (5 yogures, 4 panes, 2 jugos)
INSERT INTO lotes (id, codigo, producto_id, cantidad, fecha_vencimiento, version) VALUES
    (1, 'LOT-YOG-001', 1, 5,  CURRENT_DATE + 1,   0),
    (2, 'LOT-PAN-001', 2, 4,  CURRENT_DATE + 10,  0),
    (3, 'LOT-JUG-001', 3, 2,  CURRENT_DATE + 30,  0)
ON CONFLICT (id) DO NOTHING;

-- Ajustar secuencias
SELECT setval('categorias_id_seq', COALESCE((SELECT MAX(id) FROM categorias), 1));
SELECT setval('productos_id_seq',  COALESCE((SELECT MAX(id) FROM productos), 1));
SELECT setval('lotes_id_seq',      COALESCE((SELECT MAX(id) FROM lotes), 1));
SELECT setval('ventas_id_seq',     COALESCE((SELECT MAX(id) FROM ventas), 1));
SELECT setval('lineas_venta_id_seq', COALESCE((SELECT MAX(id) FROM lineas_venta), 1));
