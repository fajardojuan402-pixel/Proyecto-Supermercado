package com.api.supermercado.model;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
@Entity
@Table(name = "ventas",
       indexes = { @Index(name = "idx_ventas_fecha", columnList = "fecha_venta") })
public class VentaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "fecha_venta", nullable = false, updatable = false)
    private LocalDateTime fechaVenta;

    @Column(name = "caja", nullable = false, length = 60)
    private String caja;

    @Column(name = "total", nullable = false, precision = 14, scale = 2)
    private BigDecimal total;

    @Builder.Default
    @OneToMany(mappedBy = "venta", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<LineaVentaEntity> lineas = new ArrayList<>();

    public void agregarLinea(LoteEntity lote, Integer cantidad, BigDecimal precioCobrado) {
        lineas.add(LineaVentaEntity.builder()
                .venta(this)
                .lote(lote)
                .cantidad(cantidad)
                .precioCobrado(precioCobrado)
                .build());
    }

    public void calcularTotal() {
        this.total = lineas.stream()
                .map(l -> l.getPrecioCobrado().multiply(BigDecimal.valueOf(l.getCantidad())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        VentaEntity that = (VentaEntity) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override public int hashCode() { return getClass().hashCode(); }
}
