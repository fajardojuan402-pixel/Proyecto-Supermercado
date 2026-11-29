package com.api.supermercado.controller;

import com.api.supermercado.dto.request.ActualizarProductoRequest;
import com.api.supermercado.dto.request.CrearProductoRequest;
import com.api.supermercado.dto.response.ProductoResponse;
import com.api.supermercado.service.ProductoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/productos")
public class ProductoController {

    private final ProductoService productoService;

    public ProductoController(ProductoService productoService) {
        this.productoService = productoService;
    }

    /**
     * Listar con filtros: categoriaId, precioMin, precioMax, ordenarPor
     * (precio | preciodesc | nombre).
     */
    @GetMapping
    public ResponseEntity<List<ProductoResponse>> listar(
            @RequestParam(required = false) Long categoriaId,
            @RequestParam(required = false) BigDecimal precioMin,
            @RequestParam(required = false) BigDecimal precioMax,
            @RequestParam(defaultValue = "nombre") String ordenarPor) {
        return ResponseEntity.ok(productoService.listar(categoriaId, precioMin, precioMax, ordenarPor));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProductoResponse> obtener(@PathVariable Long id) {
        return ResponseEntity.ok(productoService.obtenerPorId(id));
    }

    @PostMapping
    public ResponseEntity<ProductoResponse> crear(@RequestBody @Valid CrearProductoRequest req) {
        return new ResponseEntity<>(productoService.crear(req), HttpStatus.CREATED);
    }

    @PutMapping("/{id}")
    public ResponseEntity<ProductoResponse> actualizar(
            @PathVariable Long id, @RequestBody @Valid ActualizarProductoRequest req) {
        return ResponseEntity.ok(productoService.actualizar(id, req));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> eliminar(@PathVariable Long id) {
        productoService.eliminar(id);
        return ResponseEntity.noContent().build();
    }
}
