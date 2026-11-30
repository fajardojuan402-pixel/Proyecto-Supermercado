# Roadmap de Evolución a Producto Comercial (Trabajo Futuro)

**Estado actual (`0.0.1-SNAPSHOT`):** Sistema académico completo y verificado para punto de venta, inventario por lotes, vencimientos, cierre diario y control de concurrencia en última unidad sobre Spring Boot 3.4, PostgreSQL 17, Flyway 10 y Caddy 2.

Este documento registra las capacidades identificadas para evolucionar el proyecto desde la entrega universitaria hacia un **producto comercial vendible a supermercados y comercios reales**, sin alterar el alcance actual.

---

## Resumen de Horizontes

| Horizonte | Foco principal | Valor comercial habilitado |
|---|---|---|
| **H1 — MVP Comercial** | Códigos de barras, FEFO automático, etiquetas, medios de pago y arqueo | Operación rápida en fila real y cuadre físico de efectivo/datáfono. |
| **H2 — Control y Auditoría** | Usuarios en BD, bitácora, notas crédito, IVA, costo/margen y ticket térmico | Trazabilidad antifraude, rentabilidad real y cumplimiento contable. |
| **H3 — Escala y Resiliencia** | HTTPS/TLS, multi-sucursal y contingencia *Offline-First* | Continuidad ante fallos de internet y modelo SaaS multi-tienda. |

---

## Horizonte 1 — MVP Comercial (Mayor impacto / menor fricción)

### 1.1 Identificación Física y Escaneo en Caja
* **Código de barras en catálogo (`EAN-13` / `UPC` / `SKU` interno):**
  * Agregar columna única indexada `codigo_barras` en `productos` (y opcionalmente tabla auxiliar para múltiples presentaciones/empaques por producto).
  * Adaptar `caja.html` para capturar entrada de lector físico USB/Bluetooth (emulación de teclado + `Enter`) agregando ítems al ticket sin interacción con mouse.
* **Descuento automático FEFO (*First Expired, First Out*):**
  * Actualmente `LoteRepository.findDisponiblesByProducto` ya ordena lotes con existencias por `fechaVencimiento ASC`.
  * En la versión comercial, al escanear un producto en caja, el backend distribuirá automáticamente las unidades solicitadas entre los lotes más próximos a vencer (manteniendo selección manual de lote únicamente para pesables, mermas o trazabilidad especial).
* **Sistema de etiquetado propio (Code128 / QR):**
  * Generación e impresión de etiquetas desde el panel de administración para productos sin código de fabricante (panadería, fruver, granel) y etiquetas promocionales para lotes próximos a vencer.

### 1.2 Medios de Pago y Arqueo de Caja
* **Registro de medios de pago:** Soportar efectivo (con cálculo automático de vuelto), tarjeta/datáfono, transferencia/QR y pagos divididos en un mismo comprobante.
* **Apertura y cierre de turno (Arqueo):**
  * Registrar monto base inicial en efectivo al abrir caja, movimientos menores de caja y conteo físico al finalizar turno.
  * Conciliar ventas por medio de pago reportando **sobrante o faltante** por cajero y jornada.

---

## Horizonte 2 — Control Contable, Auditoría y Multi-usuario

### 2.1 Seguridad Real y Trazabilidad
* **Usuarios y roles en PostgreSQL:** Reemplazar `InMemoryUserDetailsManager` por tabla `usuarios` con contraseñas cifradas (BCrypt/Argon2), múltiples cajeros, rotación de credenciales, sesiones de corta duración (JWT/cookies `HttpOnly`) y cambio rápido de turno por PIN.
* **Bitácora de auditoría inmutable:** Registrar `usuario_id`, `fecha_hora`, `accion`, `valor_anterior` y `valor_nuevo` ante cambios de precio en catálogo, ajustes manuales de stock, edición/eliminación de lotes y anulaciones.

### 2.2 Contabilidad, Márgenes e Impresión
* **Anulaciones y devoluciones mediante Notas Crédito:** Evitar el borrado físico de ventas; emitir documentos de reversión auditados que reingresan el stock al lote correspondiente.
* **Impuestos (IVA / exentos) e impresión térmica (`58mm` / `80mm`):** Desglose de base gravable e impuestos en comprobante y formato de salida compatible con impresoras térmicas (`ESC/POS` o vista de impresión compacta).
* **Costo de compra y stock mínimo:** Registrar costo unitario por lote para reportar **utilidad bruta/margen real** (además del ingreso) y alertas tempranas de reposición por debajo del stock mínimo.

---

## Horizonte 3 — Escala SaaS y Continuidad Operativa

* **HTTPS obligatorio en producción:** Habilitar TLS automático en Caddy asociando dominio propio (o certificado corporativo) y restringir orígenes CORS.
* **Operación *Offline-First* en caja:** Evitar que una caída del enlace de internet detenga la facturación mediante PWA + almacenamiento local (`IndexedDB`) y cola de sincronización idempotente al restablecer conexión.
* **Multi-sucursal / Multi-tenant:** Aislamiento por `sucursal_id` / `tienda_id` para comercializar la plataforma a cadenas pequeñas o múltiples clientes desde una misma infraestructura.

---

## Guía Rápida de Migraciones Futuras (Flyway `V3+`)

Al retomar el desarrollo comercial, mantener la compatibilidad histórica agregando migraciones incrementales sin modificar `V1__crear_tablas.sql` ni `V2__datos_semilla.sql`:

| Migración sugerida | Alcance en esquema PostgreSQL |
|---|---|
| `V3__codigos_barras_y_pagos.sql` | `productos.codigo_barras` (único), `productos.stock_minimo`, `productos.iva_porcentaje`, tabla `pagos_venta` y tabla `turnos_caja`. |
| `V4__usuarios_y_auditoria.sql` | Tablas `usuarios`, `auditoria_eventos`, relación `ventas.usuario_id` y `notas_credito`. |
| `V5__costos_y_sucursales.sql` | `lotes.costo_unitario` y soporte `sucursales` para operación multi-tienda. |
