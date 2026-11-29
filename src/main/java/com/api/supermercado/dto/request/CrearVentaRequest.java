package com.api.supermercado.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record CrearVentaRequest(
        @NotBlank(message = "Debe indicar la caja")
        String caja,

        @NotEmpty(message = "Debe incluir al menos una línea de venta")
        @Valid
        List<VentaLineaRequest> lineas
) {}
