package com.api.supermercado.controller;

import com.api.supermercado.dto.request.AjustarStockRequest;
import com.api.supermercado.dto.request.ActualizarLoteRequest;
import com.api.supermercado.dto.request.CrearLoteRequest;
import com.api.supermercado.dto.response.LoteResponse;
import com.api.supermercado.service.LoteService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1/lotes")
public class LoteController {

    private final LoteService loteService;

    public LoteController(LoteService loteService) {
        this.loteService = loteService;
    }

    @GetMapping
    public ResponseEntity<List<LoteResponse>> listar(
            @RequestParam(required = false) String orden,
            @RequestParam(required = false) Long categoriaId,
            @RequestParam(required = false) BigDecimal precioMin,
            @RequestParam(required = false) BigDecimal precioMax,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate venceAntesDe) {
        if (categoriaId == null && precioMin == null && precioMax == null && venceAntesDe == null) {
            return ResponseEntity.ok(loteService.listarTodos(orden));
        }
        return ResponseEntity.ok(loteService.listarTodos(orden, categoriaId, precioMin, precioMax, venceAntesDe));
    }

    @PostMapping
    public ResponseEntity<LoteResponse> crear(@RequestBody @Valid CrearLoteRequest req) {
        return new ResponseEntity<>(loteService.crear(req), HttpStatus.CREATED);
    }

    @GetMapping("/proximos-vencer")
    public ResponseEntity<List<LoteResponse>> proximosAVencer(
            @RequestParam(defaultValue = "7") @Min(1) int dias) {
        return ResponseEntity.ok(loteService.proximosAVencer(dias));
    }

    @PatchMapping("/{id}/stock")
    public ResponseEntity<LoteResponse> ajustarStock(
            @PathVariable Long id,
            @RequestBody @Valid AjustarStockRequest body) {
        return ResponseEntity.ok(loteService.ajustarStock(id, body.cantidad()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<LoteResponse> actualizar(
            @PathVariable Long id,
            @RequestBody @Valid ActualizarLoteRequest req) {
        return ResponseEntity.ok(loteService.actualizar(id, req));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> eliminar(@PathVariable Long id) {
        loteService.eliminar(id);
        return ResponseEntity.noContent().build();
    }
}
