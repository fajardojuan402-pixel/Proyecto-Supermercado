package com.api.supermercado.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record VentaLineaRequest(
        @NotNull(message = "El ID del lote es obligatorio")
        @Positive(message = "ID de lote inválido")
        Long loteId,

        @NotNull(message = "La cantidad es obligatoria")
        @Min(value = 1, message = "La cantidad debe ser al menos 1")
        @Max(value = 9999, message = "Cantidad máxima por línea: 9999")
        Integer cantidad
) {}
