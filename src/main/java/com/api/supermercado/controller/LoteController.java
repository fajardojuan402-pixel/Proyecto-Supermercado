package com.api.supermercado.controller;

import com.api.supermercado.dto.request.CrearLoteRequest;
import com.api.supermercado.dto.response.LoteResponse;
import com.api.supermercado.service.LoteService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/lotes")
public class LoteController {

    private final LoteService loteService;

    public LoteController(LoteService loteService) {
        this.loteService = loteService;
    }

    @GetMapping
    public ResponseEntity<List<LoteResponse>> listar(@RequestParam(required = false) String orden) {
        return ResponseEntity.ok(loteService.listarTodos(orden));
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
            @RequestBody Map<String, Integer> body) {
        int delta = body.getOrDefault("quantity", body.getOrDefault("cantidad", 0));
        return ResponseEntity.ok(loteService.ajustarStock(id, delta));
    }
}
