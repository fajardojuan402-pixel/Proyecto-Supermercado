package com.api.supermercado.controller;

import com.api.supermercado.dto.request.CrearVentaRequest;
import com.api.supermercado.dto.response.VentaPageResponse;
import com.api.supermercado.dto.response.VentaResponse;
import com.api.supermercado.service.VentaService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ventas")
public class VentaController {

    private final VentaService ventaService;

    public VentaController(VentaService ventaService) {
        this.ventaService = ventaService;
    }

    @GetMapping
    public ResponseEntity<VentaPageResponse> listar(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(ventaService.listar(page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<VentaResponse> obtener(@PathVariable Long id) {
        return ResponseEntity.ok(ventaService.obtenerPorId(id));
    }

    @PostMapping
    public ResponseEntity<VentaResponse> crear(@RequestBody @Valid CrearVentaRequest req) {
        return new ResponseEntity<>(ventaService.crearVenta(req), HttpStatus.CREATED);
    }
}
