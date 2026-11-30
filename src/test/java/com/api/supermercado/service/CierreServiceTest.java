package com.api.supermercado.service;

import com.api.supermercado.dto.response.CierreJornadaResponse;
import com.api.supermercado.model.LoteEntity;
import com.api.supermercado.model.ProductoEntity;
import com.api.supermercado.model.VentaEntity;
import com.api.supermercado.repository.LineaVentaRepository;
import com.api.supermercado.repository.VentaRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CierreServiceTest {

    @Mock private VentaRepository ventaRepository;
    @Mock private LineaVentaRepository lineaVentaRepository;

    @InjectMocks private CierreService cierreService;

    @Test
    @DisplayName("Cierre concilia totales por categoría, ranking con cero ventas y comprobantes del día")
    void cerrarJornada_conciliaComprobantesYLimites() {
        LocalDate fecha = LocalDate.of(2026, 11, 30);
        LocalDateTime desde = fecha.atStartOfDay();
        LocalDateTime hasta = fecha.plusDays(1).atStartOfDay();

        when(ventaRepository.sumTotalEnRango(desde, hasta)).thenReturn(new BigDecimal("11000.00"));
        when(lineaVentaRepository.ventasPorCategoria(desde, hasta)).thenReturn(List.of(
                new Object[]{"Lácteos", 3L, new BigDecimal("9000.00")},
                new Object[]{"Panadería", 1L, new BigDecimal("2000.00")},
                new Object[]{"Bebidas", 0L, BigDecimal.ZERO}
        ));
        when(lineaVentaRepository.rankingProductos(desde, hasta)).thenReturn(List.of(
                new Object[]{1L, "Yogur Natural 200g", "Lácteos", 3L, new BigDecimal("9000.00")},
                new Object[]{2L, "Pan Tajado 500g", "Panadería", 1L, new BigDecimal("2000.00")},
                new Object[]{3L, "Jugo de Naranja 1L", "Bebidas", 0L, BigDecimal.ZERO}
        ));

        VentaEntity venta = VentaEntity.builder()
                .id(1L)
                .fechaVenta(fecha.atTime(10, 0))
                .caja("CAJA-01")
                .total(new BigDecimal("11000.00"))
                .build();
        ProductoEntity yogur = ProductoEntity.builder().id(1L).nombre("Yogur").precio(new BigDecimal("3000.00")).build();
        LoteEntity lote = LoteEntity.builder().id(1L).codigo("LOT-YOG-001").producto(yogur).build();
        venta.agregarLinea(lote, 3, new BigDecimal("3000.00"));

        when(ventaRepository.findEnRangoConLineas(desde, hasta)).thenReturn(List.of(venta));

        CierreJornadaResponse res = cierreService.cerrarJornada(fecha);

        assertEquals(new BigDecimal("11000.00"), res.totalPesos());
        assertEquals(new BigDecimal("11000.00"), res.totalConciliadoPorLineas());
        assertEquals(4L, res.totalUnidades());
        assertEquals(3, res.rankingProductos().size());
        assertEquals(0L, res.rankingProductos().get(2).unidadesVendidas());
        assertEquals(1, res.comprobantes().size());
        assertEquals("CAJA-01", res.comprobantes().get(0).caja());

        verify(ventaRepository).sumTotalEnRango(desde, hasta);
    }
}
