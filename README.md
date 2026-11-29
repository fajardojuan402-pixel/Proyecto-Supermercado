# Supermercado API

API REST para ventas e inventario de un supermercado, con gestión de **lotes**, **vencimientos**, **cierre de jornada** y control de concurrencia.

Tecnologías: **Spring Boot 3.4.1 · PostgreSQL 16 · Flyway · Spring Security · Java 21**

---

## Modelo de datos

```
categorias ──< productos ──< lotes ──< lineas_venta >── ventas
```

| Tabla | Descripción |
|-------|-------------|
| `categorias` | Lácteos, Panadería, Bebidas, etc. |
| `productos` | Nombre + precio vigente en catálogo |
| `lotes` | Cantidad, fecha de vencimiento y versión (control concurrencia) |
| `ventas` | Comprobante: fecha, caja y total |
| `lineas_venta` | Lote, cantidad y **precio_cobrado** (histórico — no cambia si el catálogo cambia) |

---

## Requisitos previos

| Herramienta | Versión mínima |
|-------------|---------------|
| Java | 21 |
| Maven | 3.9+ |
| Docker & Docker Compose | 24+ |

---

## 1. Levantar la base de datos

```bash
# Copia y ajusta las variables de entorno
cp .env.example .env

# Levanta PostgreSQL con volumen persistente
docker compose up -d

# Verifica que esté sano
docker compose ps
# Estado esperado: supermercado_db  running (healthy)
```

---

## 2. Cargar el seed

Las migraciones y el seed **se aplican automáticamente** al arrancar la API (Flyway).

| Migración | Contenido |
|-----------|-----------|
| `V1__init_schema.sql` | Esquema completo de tablas e índices |
| `V2__seed_sandbox.sql` | Datos del sandbox: 5 yogures, 4 panes, 2 jugos + venta de 3 yogures y 1 pan |

Para aplicarlas manualmente:
```bash
mvn flyway:migrate \
  -Dflyway.url=jdbc:postgresql://localhost:5432/supermercado \
  -Dflyway.user=postgres \
  -Dflyway.password=secret
```

---

## 3. Ejecutar la API

```bash
# En PowerShell: exportar variables del .env
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#][^=]+)=(.+)$') {
        [System.Environment]::SetEnvironmentVariable($matches[1].Trim(), $matches[2].Trim(), 'Process')
    }
}

mvn spring-boot:run
```

API disponible en: `http://localhost:8080`

### Variables de entorno

| Variable | Descripción | Default |
|----------|-------------|---------|
| `DB_URL` | URL JDBC PostgreSQL | `jdbc:postgresql://localhost:5432/supermercado` |
| `DB_USERNAME` | Usuario BD | `postgres` |
| `DB_PASSWORD` | Contraseña BD | `secret` |
| `SERVER_PORT` | Puerto del servidor | `8080` |
| `ADMIN_USERNAME / ADMIN_PASSWORD` | Credenciales administrador | `admin / admin123` |
| `CAJERO_USERNAME / CAJERO_PASSWORD` | Credenciales cajero | `cajero / cajero123` |

---

## 4. Roles y permisos

| Endpoint | ADMIN | CAJERO |
|----------|-------|--------|
| GET categorías, productos, lotes | ✅ | ✅ |
| POST/PUT/DELETE productos, lotes | ✅ | ❌ |
| GET/POST ventas | ✅ | ✅ |
| GET `/cierre` | ✅ | ❌ |
| GET `/lotes/proximos-vencer` | ✅ | ❌ |

---

## 5. Endpoints

### Categorías
| Método | Ruta | Descripción |
|--------|------|-------------|
| GET | `/api/v1/categorias` | Listar todas |
| POST | `/api/v1/categorias` | Crear (ADMIN) |

### Productos (filtros y orden)
| Método | Ruta | Descripción |
|--------|------|-------------|
| GET | `/api/v1/productos?categoriaId=&precioMin=&precioMax=&ordenarPor=` | Listar con filtros |
| POST | `/api/v1/productos` | Crear (ADMIN) |
| PUT | `/api/v1/productos/{id}` | Actualizar precio/nombre (ADMIN) |
| DELETE | `/api/v1/productos/{id}` | Eliminar (ADMIN) |

### Lotes
| Método | Ruta | Descripción |
|--------|------|-------------|
| GET | `/api/v1/lotes` | Listar todos |
| POST | `/api/v1/lotes` | Registrar lote (ADMIN) |
| GET | `/api/v1/lotes/proximos-vencer?dias=7` | Lotes con existencias que vencen en N días (ADMIN) |

### Ventas
| Método | Ruta | Descripción |
|--------|------|-------------|
| GET | `/api/v1/ventas?page=0&size=10` | Listar comprobantes |
| GET | `/api/v1/ventas/{id}` | Ver comprobante |
| POST | `/api/v1/ventas` | Registrar venta (bloqueo pesimista por lote) |

### Cierre de jornada (ADMIN)
| Método | Ruta | Descripción |
|--------|------|-------------|
| GET | `/api/v1/cierre?fecha=2026-11-29` | Total, ranking y ventas por categoría |

---

## 6. Correr pruebas unitarias

```bash
mvn test
```

Los 5 tests en `VentaServiceTest` cubren:
1. ✅ Venta del sandbox (3 yogures + 1 pan → $11.000)
2. ✅ Stock insuficiente → mensaje con producto y cantidad disponible
3. ✅ Rollback: si falla una línea, ninguna se persiste
4. ✅ Lote inexistente → excepción clara
5. ✅ Última unidad → solo una caja confirma, la otra recibe 409

## 7. Correr pruebas de integración

```bash
# Requiere PostgreSQL activo
mvn verify
```

---

## 8. Ejemplos curl — Prueba del sandbox

### Consultar el inventario

```bash
curl -s -u admin:admin123 "http://localhost:8080/api/v1/productos" | jq .
```

### Registrar la venta (3 yogures lote 1 + 1 pan lote 2)

```bash
curl -s -u cajero:cajero123 \
  -X POST http://localhost:8080/api/v1/ventas \
  -H "Content-Type: application/json" \
  -d '{
    "caja": "CAJA-01",
    "lineas": [
      { "loteId": 1, "cantidad": 3 },
      { "loteId": 2, "cantidad": 1 }
    ]
  }' | jq .
```

**Respuesta esperada (HTTP 201):**
```json
{
  "id": 1,
  "fechaVenta": "2026-11-29T10:00:00",
  "caja": "CAJA-01",
  "lineas": [
    { "nombreProducto": "Yogur Natural 200g", "categoria": "Lácteos",   "cantidad": 3, "precioCobrado": 3000.00, "subtotal": 9000.00 },
    { "nombreProducto": "Pan Tajado 500g",    "categoria": "Panadería", "cantidad": 1, "precioCobrado": 2000.00, "subtotal": 2000.00 }
  ],
  "total": 11000.00
}
```

### Cierre de jornada

```bash
curl -s -u admin:admin123 \
  "http://localhost:8080/api/v1/cierre?fecha=2026-11-29" | jq .
```

**Resultado esperado:**
```json
{
  "totalPesos": 11000.00,
  "totalUnidades": 4,
  "ventasPorCategoria": [
    { "categoria": "Lácteos",   "unidades": 3, "valor": 9000.00 },
    { "categoria": "Panadería", "unidades": 1, "valor": 2000.00 },
    { "categoria": "Bebidas",   "unidades": 0, "valor": 0.00    }
  ],
  "rankingProductos": [
    { "nombre": "Yogur Natural 200g",  "unidadesVendidas": 3 },
    { "nombre": "Pan Tajado 500g",     "unidadesVendidas": 1 },
    { "nombre": "Jugo de Naranja 1L",  "unidadesVendidas": 0 }
  ]
}
```

### Lotes próximos a vencer (yogur vence mañana → aparece en 7 días)

```bash
curl -s -u admin:admin123 \
  "http://localhost:8080/api/v1/lotes/proximos-vencer?dias=7" | jq .
```

**Respuesta esperada:**
```json
[
  {
    "id": 1,
    "codigo": "LOT-YOG-001",
    "nombreProducto": "Yogur Natural 200g",
    "categoria": "Lácteos",
    "cantidad": 2,
    "fechaVencimiento": "2026-11-30"
  }
]
```
*(stock = 2 unidades restantes tras la venta de 3)*

### Prueba de concurrencia — Última unidad del jugo (lote 3)

```bash
# Primero agregar 1 jugo extra para tener solo 1 unidad (el seed ya tiene 2;
# aquí usamos el lote 3 con cantidad=2 — ajusta al lote que tenga cantidad=1)

# CAJA-01 compra la última unidad → HTTP 201
curl -s -u cajero:cajero123 \
  -X POST http://localhost:8080/api/v1/ventas \
  -H "Content-Type: application/json" \
  -d '{ "caja": "CAJA-01", "lineas": [{ "loteId": 3, "cantidad": 2 }] }' | jq .

# CAJA-02 intenta comprar → HTTP 409 (stock agotado)
curl -s -u cajero:cajero123 \
  -X POST http://localhost:8080/api/v1/ventas \
  -H "Content-Type: application/json" \
  -d '{ "caja": "CAJA-02", "lineas": [{ "loteId": 3, "cantidad": 1 }] }' | jq .
```

**Respuesta CAJA-02 (HTTP 409):**
```json
{
  "status": 409,
  "error": "Stock insuficiente",
  "detalle": "Stock insuficiente en lote 'LOT-JUG-001' del producto 'Jugo de Naranja 1L'. Disponible: 0, Solicitado: 1"
}
```
