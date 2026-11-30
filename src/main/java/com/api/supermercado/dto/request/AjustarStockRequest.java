package com.api.supermercado.dto.request;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Request body for adjusting a batch stock delta (positive or negative).
 */
public record AjustarStockRequest(
        @NotNull(message = "Debe indicar la cantidad de ajuste")
        @Min(value = -9999, message = "Ajuste mínimo permitido: -9999")
        @Max(value = 9999, message = "Ajuste máximo permitido: 9999")
        @JsonAlias("quantity")
        Integer cantidad
) {}
