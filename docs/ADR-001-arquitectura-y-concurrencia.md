# ADR-001: Arquitectura, Control de Concurrencia y Despliegue en AWS Academy

**Estado:** Aceptado · **Versión de sistema:** `0.0.1-SNAPSHOT` · **Fecha:** 2026-11-30

**Decisión resumida:** Se adopta una arquitectura de **monolito modular Spring Boot 3.4 (2 réplicas detrás de Caddy)** sobre **EC2 con Docker Compose y PostgreSQL 17**, protegiendo la venta de la última unidad mediante **bloqueo pesimista por fila (`SELECT ... FOR UPDATE`) con adquisición ordenada por `loteId`**, frente a actualización condicional atómica y frente a despliegue gestionado ECS/RDS.

---

## 1. Usuarios y Restricciones

### 1.1 Actores del Sistema

| Perfil / Actor | Rol técnico | Responsabilidades clave |
|---|---|---|
| **Cajero** | `ROLE_CAJERO` | Consulta catálogo y existencias por lote, arma el ticket de venta, confirma el cobro atómico y recibe alertas precisas ante saldo insuficiente. |
| **Administrador** | `ROLE_ADMIN` | Gestiona categorías, productos, precios y lotes; filtra/ordena inventario por precio, categoría y vencimiento; ejecuta el cierre diario con conciliación de comprobantes y ranking (incluidos cero ventas); consulta vencimientos próximos. |
| **Operador / Evaluador** | Infraestructura AWS | Despliega la pila en AWS Academy, ejecuta carga inicial del sandbox, verifica concurrencia y retira recursos sin dejar costos activos. |

### 1.2 Restricciones de Diseño

1. **Consistencia ACID bajo múltiples réplicas:** El balanceador Caddy distribuye tráfico en *round-robin* entre `api-a` y `api-b`. Los bloqueos en memoria de la JVM no protegen la última unidad; la exclusión mutua debe residir en **PostgreSQL**.
2. **Atomicidad de comprobante multi-línea:** Si falla la línea $k$ de un ticket, no puede quedar ni la cabecera ni las líneas $1 \dots k-1$ ni descuentos parciales de inventario.
3. **Inmutabilidad histórica de precios:** Cambiar el precio de un producto en el catálogo nunca debe alterar el monto cobrado en comprobantes ya emitidos ni los cierres pasados.
4. **Restricciones de AWS Academy Learner Lab:** Crédito educativo acotado, permisos IAM restringidos al rol `LabRole` (no es viable depender de creación libre de roles IAM o despliegues RDS Multi-AZ costosos) y **cero credenciales en Git**.

---

## 2. Decisión 1 — Concurrencia en la Venta Simultánea de la Última Unidad

### 2.1 Alternativas Evaluadas

- **Alternativa A (Adoptada): Bloqueo Pesimista por Lote (`SELECT ... FOR UPDATE`) ordenado por `loteId`**  
  Implementada en `LoteRepository.findByIdWithLock` (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) y `VentaService.crearVenta`. Antes de bloquear, las líneas del ticket se consolidan y ordenan por `loteId` ascendente para evitar *deadlocks* cruzados.
- **Alternativa B (Evaluada y medida): Actualización Condicional Atómica (`UPDATE ... WHERE cantidad >= :n`)**  
  Implementada en `LoteRepository.descontarSiHayStock` y `VentaService.crearVentaConActualizacionCondicional`: ejecuta `UPDATE lotes SET cantidad = cantidad - :n, version = version + 1 WHERE id = :id AND cantidad >= :n` y verifica filas afectadas (`0` $\rightarrow$ consulta causa y lanza excepción para rollback).

### 2.2 Comparativa Técnica y Evidencia de Pruebas

Las pruebas de integración reales contra **PostgreSQL 17.12 + Flyway 10.20.1** (`SupermercadoSandboxAndConcurrenciaIT`) lanzaron dos hilos sincronizados con `CountDownLatch` sobre un lote con `cantidad = 1`:

| Criterio | Alternativa A: `SELECT ... FOR UPDATE` (Adoptada) | Alternativa B: `UPDATE ... WHERE cantidad >= :n` |
|---|---|---|
| **Resultado en prueba real (2 hilos sobre 1 unidad)** | `status=[201, 409]`, saldo final `0`, `1` venta en BD | `resultados=[OK, CONFLICT]`, saldo final `0`, `1` venta en BD |
| **Tiempo observado en test IT** | `81 ms` (flujo HTTP completo con Tomcat + Security + Lock) | `21 ms` (invocación directa de servicio) |
| **Mensajes de diagnóstico al cajero** | Lee la entidad bloqueada antes de mutar: informa producto, lote y **saldo exacto disponible** en la misma lectura. | Cuando `UPDATE` retorna `0` filas, requiere una segunda consulta (`SELECT`) para distinguir *lote inexistente* de *saldo insuficiente* y obtener el disponible. |
| **Tickets multi-línea y prevención de deadlocks** | Al ordenar `loteId` ascendente antes de bloquear, garantiza orden determinístico de locks en todo el ticket antes de calcular totales o insertar `ventas`. | Si falla la línea 2 tras haber actualizado la línea 1, `UPDATE` ya adquirió lock exclusivo hasta `ROLLBACK`; sigue requiriendo orden por `loteId` para evitar deadlocks en contención alta. |
| **Integración con JPA / Hibernate** | Trabaja nativamente sobre entidades administradas y dirty-checking dentro de `@Transactional`. | Al ser JPQL `@Modifying`, invalida el caché de primer nivel (`clearAutomatically = true`) y exige incrementar `@Version` manualmente. |
| **Costo computacional / contención** | Mantiene el row-lock durante la transacción corta (~1–5 ms en BD); bajo alta contención sobre un mismo SKU puede encolar conexiones del pool HikariCP. | Menor duración de lock por línea si no hay lectura previa, ideal para contadores simples sin lectura posterior de la entidad. |

**Justificación de la elección:** Para un punto de venta de supermercado con tickets de múltiples líneas, necesidad de devolver el saldo exacto en un único flujo sobre entidades JPA y un pool HikariCP dimensionado (`maximum-pool-size=10`), **Alternativa A (`SELECT ... FOR UPDATE` ordenado por `loteId`)** ofrece la mejor relación entre simplicidad de mantenimiento, ausencia de *dirty reads* o inconsistencias en caché de primer nivel de Hibernate y claridad transaccional, cumpliendo con 0 sobreventas en la prueba real.

### 2.3 Comportamiento Garantizado por el Modelo

1. **Qué respuesta recibe cada caja:**
   - **Caja ganadora (`CAJA-01`):** adquiere el bloqueo exclusivo sobre la fila del lote, descuenta `1 -> 0`, registra `precio_cobrado`, hace `COMMIT` y recibe **`HTTP 201 Created`** con el JSON del comprobante.
   - **Caja perdedora (`CAJA-02`):** queda esperando en PostgreSQL a que `CAJA-01` libere el row-lock. Al ejecutarse `COMMIT`, lee `cantidad = 0`, dispara `StockInsuficienteException`, ejecuta `ROLLBACK` y recibe **`HTTP 409 Conflict`** con el nombre del producto, código de lote, disponible (`0`) y solicitado (`1`).
2. **Qué ocurre si falla una línea de una compra multi-línea:**  
   Toda la operación `VentaService.crearVenta` corre bajo `@Transactional`. Si la línea 1 es válida y la línea 2 no tiene stock suficiente, la excepción runtime provoca **`ROLLBACK` completo** en PostgreSQL: no se crea fila en `ventas`, no se crean filas en `lineas_venta` y el stock del lote de la línea 1 permanece intacto (verificado en `rollbackTotal_siFallaSegundaLinea`).
3. **Qué ocurre ante un cambio de precio en el catálogo:**  
   `lineas_venta.precio_cobrado` almacena una copia del `productos.precio` vigente al confirmar la venta. Un `PUT /api/v1/productos/{id}` posterior actualiza solo futuros comprobantes; los anteriores conservan su valor cobrado original y el cierre histórico no se altera (verificado en `cambioPrecioCatalogo_conservaHistorico`).

---

## 3. Decisión 2 — Topología y Despliegue en AWS Academy

| Criterio | Opción A: EC2 única + Docker Compose (Adoptada) | Opción B: ALB + ECS Fargate + Amazon RDS |
|---|---|---|
| **Costo estimado (sandbox/mes)** | **~$15 USD/mes** (`t3.small` on-demand + 20 GB EBS gp3; $0 si se apaga al terminar práctica) | **~$55–$70 USD/mes** (ALB + 2 tareas Fargate + RDS `db.t4g.micro` + tráfico NAT/AZ) |
| **Compatibilidad AWS Academy** | Alta: requiere solo permisos básicos de EC2, VPC y Security Groups bajo `LabRole`. | Media/Baja: suele requerir roles de ejecución ECS y configuración VPC multi-subred que pueden chocar con límites del Learner Lab. |
| **Latencia API ↔ PostgreSQL** | `< 1 ms` dentro de la red *bridge* de Docker en el mismo host. | `1–3 ms` entre subredes/ENIs. |
| **Operación y retiro** | Un único `docker compose up -d` y `docker compose down -v` + terminación de EC2. | Múltiples recursos desacoplados con riesgo de olvidar un ALB o volumen RDS activo. |

**Justificación:** Siguiendo la arquitectura de referencia **LibreReserva**, el despliegue en **una instancia EC2 con Docker Compose, Caddy, 2 réplicas Spring Boot y volumen persistente para PostgreSQL** minimiza costos de crédito en AWS Academy, elimina la dependencia de servicios gestionados costosos y permite demostrar concurrencia multi-instancia real (`api-a` y `api-b` contra la misma BD).

---

## 4. Diagramas de Arquitectura y Secuencia

### 4.1 Diagrama C4 — Nivel 1: Contexto del Sistema

```mermaid
flowchart TB
    cajero["Cajero<br/>(Operación de punto de venta)"]
    admin["Administrador<br/>(Catálogo, inventario, cierre y vencimientos)"]
    sistema["Sistema Supermercado<br/>(API REST Spring Boot + SPA Web + PostgreSQL)<br/>Desplegado en AWS EC2 Sandbox"]

    cajero -->|"Registra ventas y consulta lotes (HTTP/Basic)"| sistema
    admin -->|"Administra catálogo, consulta cierre diario y vencimientos"| sistema
```

### 4.2 Diagrama C4 — Nivel 2: Contenedores

```mermaid
flowchart LR
    user["Navegador Web<br/>(caja.html / admin.html / index.html)"]

    subgraph ec2["Instancia AWS EC2 — Docker Compose"]
        caddy["Caddy 2 Reverse Proxy<br/>:8080<br/>Sirve estáticos + Round-Robin /api/*"]
        apia["API Instancia A<br/>Spring Boot 3.4 / Java 21<br/>Spring Security + JPA + HikariCP"]
        apib["API Instancia B<br/>Spring Boot 3.4 / Java 21<br/>Spring Security + JPA + HikariCP"]
        flyway["Contenedor Init Migración<br/>Flyway 10<br/>Ejecuta V1 y V2 al iniciar"]
        pg[("PostgreSQL 17<br/>Red interna Docker (puerto 5432 cerrado al exterior)")]
        vol[("Volumen Docker<br/>supermercado_pg")]
    end

    user -->|"HTTP :8080"| caddy
    caddy -->|"Estáticos /frontend"| user
    caddy -->|"HTTP :8080"| apia
    caddy -->|"HTTP :8080"| apib
    flyway -->|"DDL + Seed (una sola vez)"| pg
    apia -->|"JDBC / Pool HikariCP"| pg
    apib -->|"JDBC / Pool HikariCP"| pg
    pg --- vol
```

### 4.3 Diagrama de Secuencia UML — Venta Simultánea de la Última Unidad

```mermaid
sequenceDiagram
    autonumber
    actor C1 as CAJA-01
    actor C2 as CAJA-02
    participant Proxy as Caddy (:8080)
    participant A as api-a (Spring Boot)
    participant B as api-b (Spring Boot)
    participant DB as PostgreSQL 17 (lote id=3, cantidad=1)

    par Solicitud simultánea de última unidad
        C1->>Proxy: POST /api/v1/ventas (loteId=3, cantidad=1)
        Proxy->>A: Forward (round-robin)
    and
        C2->>Proxy: POST /api/v1/ventas (loteId=3, cantidad=1)
        Proxy->>B: Forward (round-robin)
    end

    A->>DB: BEGIN
    B->>DB: BEGIN
    A->>DB: SELECT * FROM lotes WHERE id=3 FOR UPDATE
    Note over DB: Row-lock otorgado a api-a (cantidad=1)
    B->>DB: SELECT * FROM lotes WHERE id=3 FOR UPDATE
    Note over B,DB: api-b bloqueado esperando liberación de fila

    A->>DB: UPDATE lotes SET cantidad=0 WHERE id=3
    A->>DB: INSERT INTO ventas (...) / INSERT INTO lineas_venta (precio_cobrado)
    A->>DB: COMMIT
    DB-->>A: OK (lock liberado)
    A-->>C1: HTTP 201 Created (Comprobante emitido)

    DB-->>B: Retorna fila desbloqueada (cantidad=0)
    Note over B: Valida cantidad (0) < solicitada (1) -> StockInsuficienteException
    B->>DB: ROLLBACK
    B-->>C2: HTTP 409 Conflict ("Stock insuficiente... Disponible: 0, Solicitado: 1")
```
