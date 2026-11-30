package com.api.supermercado.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;

/**
 * Datos permitidos al editar un lote existente desde administración.
 */
public record ActualizarLoteRequest(
        @NotNull(message = "Debe indicar el ID del producto")
        @Positive(message = "ID de producto inválido")
        Long productoId,

        @NotBlank(message = "El código del lote es obligatorio")
        String codigo,

        @NotNull(message = "La cantidad es obligatoria")
        @Min(value = 0, message = "La cantidad no puede ser negativa")
        @Max(value = 99999, message = "Cantidad máxima permitida: 99999")
        Integer cantidad,

        @NotNull(message = "La fecha de vencimiento es obligatoria")
        LocalDate fechaVencimiento
) {}
