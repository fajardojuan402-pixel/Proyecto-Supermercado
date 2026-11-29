package com.api.supermercado.dto.response;

import java.util.List;

public record VentaPageResponse(
        List<VentaResponse> content,
        int page,
        int size,
        int totalPages,
        long totalElements,
        boolean first,
        boolean last
) {}
