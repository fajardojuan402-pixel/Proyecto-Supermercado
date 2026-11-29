package com.api.supermercado.dto.response;

import java.time.LocalDateTime;

public record ErrorResponse(
        int status,
        String error,
        String detalle,
        String path,
        LocalDateTime timestamp
) {}
