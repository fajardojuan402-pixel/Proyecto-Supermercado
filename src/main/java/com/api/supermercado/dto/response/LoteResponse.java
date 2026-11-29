package com.api.supermercado.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;

public record LoteResponse(
        Long id,
        String codigo,
        Long productoId,
        String nombreProducto,
        String categoria,
        BigDecimal precio,
        Integer cantidad,
        LocalDate fechaVencimiento,
        Long diasParaVencer
) {}
