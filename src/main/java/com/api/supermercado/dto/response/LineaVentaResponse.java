package com.api.supermercado.dto.response;

import java.math.BigDecimal;

public record LineaVentaResponse(
        Long loteId,
        String codigoLote,
        Long productoId,
        String nombreProducto,
        String categoria,
        Integer cantidad,
        BigDecimal precioCobrado,
        BigDecimal subtotal
) {}
