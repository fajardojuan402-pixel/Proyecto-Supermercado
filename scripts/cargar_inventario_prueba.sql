-- ============================================================
--  scripts/cargar_inventario_prueba.sql
--  Archivo independiente para reiniciar y cargar el inventario
--  de prueba del sandbox (5 yogures, 4 panes, 2 jugos).
-- ============================================================

BEGIN;

TRUNCATE TABLE lineas_venta, ventas, lotes, productos, categorias RESTART IDENTITY CASCADE;

INSERT INTO categorias (id, nombre) VALUES
    (1, 'Lácteos'),
    (2, 'Panadería'),
    (3, 'Bebidas');

INSERT INTO productos (id, nombre, precio, categoria_id) VALUES
    (1, 'Yogur Natural 200g',  3000.00, 1),
    (2, 'Pan Tajado 500g',     2000.00, 2),
    (3, 'Jugo de Naranja 1L',  4000.00, 3);

INSERT INTO lotes (id, codigo, producto_id, cantidad, fecha_vencimiento, version) VALUES
    (1, 'LOT-YOG-001', 1, 5,  CURRENT_DATE + 1,   0),
    (2, 'LOT-PAN-001', 2, 4,  CURRENT_DATE + 10,  0),
    (3, 'LOT-JUG-001', 3, 2,  CURRENT_DATE + 30,  0);

SELECT setval('categorias_id_seq', 3);
SELECT setval('productos_id_seq',  3);
SELECT setval('lotes_id_seq',      3);
SELECT setval('ventas_id_seq',     1, false);
SELECT setval('lineas_venta_id_seq', 1, false);

COMMIT;
