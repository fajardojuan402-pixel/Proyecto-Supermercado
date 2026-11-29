package com.api.supermercado.controller;

import com.api.supermercado.dto.response.CierreJornadaResponse;
import com.api.supermercado.service.CierreService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/cierre")
public class CierreController {

    private final CierreService cierreService;

    public CierreController(CierreService cierreService) {
        this.cierreService = cierreService;
    }

    /**
     * Cierre de jornada. Si no se indica fecha, usa hoy.
     * Solo ADMIN.
     */
    @GetMapping
    public ResponseEntity<CierreJornadaResponse> cierre(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha) {
        LocalDate dia = fecha != null ? fecha : LocalDate.now();
        return ResponseEntity.ok(cierreService.cerrarJornada(dia));
    }
}
