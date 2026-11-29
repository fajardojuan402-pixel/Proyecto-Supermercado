package com.api.supermercado.dto.response;

import java.math.BigDecimal;

public record ProductoResponse(
        Long id,
        String nombre,
        BigDecimal precio,
        CategoriaResponse categoria,
        int stockTotal   // suma de todos los lotes con existencias
) {}
