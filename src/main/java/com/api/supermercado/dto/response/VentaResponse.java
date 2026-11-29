package com.api.supermercado.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record VentaResponse(
        Long id,
        LocalDateTime fechaVenta,
        String caja,
        List<LineaVentaResponse> lineas,
        BigDecimal total
) {}
