-- ============================================================
--  V1__init_schema.sql
--  Esquema inicial: supermercado con lotes y comprobantes
-- ============================================================

-- Categorías de productos
CREATE TABLE IF NOT EXISTS categorias (
    id     BIGSERIAL    NOT NULL,
    nombre VARCHAR(100) NOT NULL,
    CONSTRAINT pk_categorias   PRIMARY KEY (id),
    CONSTRAINT uq_cat_nombre   UNIQUE (nombre)
);

-- Catálogo de productos
CREATE TABLE IF NOT EXISTS productos (
    id           BIGSERIAL      NOT NULL,
    nombre       VARCHAR(150)   NOT NULL,
    precio       NUMERIC(12, 2) NOT NULL CHECK (precio > 0),
    categoria_id BIGINT         NOT NULL,
    CONSTRAINT pk_productos        PRIMARY KEY (id),
    CONSTRAINT fk_prod_categoria   FOREIGN KEY (categoria_id) REFERENCES categorias(id)
);

CREATE INDEX IF NOT EXISTS idx_prod_categoria ON productos(categoria_id);
CREATE INDEX IF NOT EXISTS idx_prod_precio     ON productos(precio);

-- Lotes de inventario (uno por cada entrega / vencimiento distinto)
CREATE TABLE IF NOT EXISTS lotes (
    id                BIGSERIAL    NOT NULL,
    codigo            VARCHAR(60)  NOT NULL,
    producto_id       BIGINT       NOT NULL,
    cantidad          INTEGER      NOT NULL CHECK (cantidad >= 0),
    fecha_vencimiento DATE         NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_lotes          PRIMARY KEY (id),
    CONSTRAINT fk_lote_producto  FOREIGN KEY (producto_id) REFERENCES productos(id)
);

CREATE INDEX IF NOT EXISTS idx_lotes_vencimiento  ON lotes(fecha_vencimiento);
CREATE INDEX IF NOT EXISTS idx_lotes_producto      ON lotes(producto_id);

-- Cabecera del comprobante de venta
CREATE TABLE IF NOT EXISTS ventas (
    id          BIGSERIAL      NOT NULL,
    fecha_venta TIMESTAMP      NOT NULL,
    caja        VARCHAR(60)    NOT NULL,
    total       NUMERIC(14, 2) NOT NULL CHECK (total >= 0),
    CONSTRAINT pk_ventas PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ventas_fecha ON ventas(fecha_venta);
CREATE INDEX IF NOT EXISTS idx_ventas_caja  ON ventas(caja);

-- Líneas del comprobante
-- precio_cobrado guarda el valor vigente al momento de la venta
-- (inmutable aunque el catálogo cambie después)
CREATE TABLE IF NOT EXISTS lineas_venta (
    id             BIGSERIAL      NOT NULL,
    venta_id       BIGINT         NOT NULL,
    lote_id        BIGINT         NOT NULL,
    cantidad       INTEGER        NOT NULL CHECK (cantidad > 0),
    precio_cobrado NUMERIC(12, 2) NOT NULL CHECK (precio_cobrado > 0),
    CONSTRAINT pk_lineas_venta       PRIMARY KEY (id),
    CONSTRAINT fk_lv_venta           FOREIGN KEY (venta_id) REFERENCES ventas(id) ON DELETE CASCADE,
    CONSTRAINT fk_lv_lote            FOREIGN KEY (lote_id)  REFERENCES lotes(id)
);

CREATE INDEX IF NOT EXISTS idx_lv_venta   ON lineas_venta(venta_id);
CREATE INDEX IF NOT EXISTS idx_lv_lote    ON lineas_venta(lote_id);
