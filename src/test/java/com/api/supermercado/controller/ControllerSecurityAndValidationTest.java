package com.api.supermercado.controller;

import com.api.supermercado.config.SecurityConfig;
import com.api.supermercado.exception.GlobalExceptionHandler;
import com.api.supermercado.service.LoteService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, LoteController.class})
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = {
        "app.security.admin.username=jefe",
        "app.security.admin.password=test-admin-pass",
        "app.security.cajero.username=operador",
        "app.security.cajero.password=test-cajero-pass"
})
class ControllerSecurityAndValidationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LoteService loteService;

    @Test
    @DisplayName("/api/v1/auth/me devuelve el rol real desde el backend aunque el usuario no se llame 'admin'")
    void authMe_devuelveRolReal() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me").with(httpBasic("jefe", "test-admin-pass")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("jefe"))
                .andExpect(jsonPath("$.role").value("ADMIN"));

        mockMvc.perform(get("/api/v1/auth/me").with(httpBasic("operador", "test-cajero-pass")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("operador"))
                .andExpect(jsonPath("$.role").value("CAJERO"));
    }

    @Test
    @DisplayName("GET /api/v1/lotes/proximos-vencer rechaza CAJERO con 403 Forbidden")
    void proximosVencer_soloAdmin() throws Exception {
        mockMvc.perform(get("/api/v1/lotes/proximos-vencer").with(httpBasic("operador", "test-cajero-pass")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("GET /api/v1/lotes/proximos-vencer con dias=0 devuelve 400 Bad Request")
    void proximosVencer_diasInvalidos_devuelve400() throws Exception {
        mockMvc.perform(get("/api/v1/lotes/proximos-vencer?dias=0")
                        .with(httpBasic("jefe", "test-admin-pass")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Parámetro inválido"));
    }

    @Test
    @DisplayName("PATCH /api/v1/lotes/{id}/stock valida DTO obligatorio")
    void ajustarStock_rechazaSinCantidad() throws Exception {
        mockMvc.perform(patch("/api/v1/lotes/1/stock")
                        .with(httpBasic("jefe", "test-admin-pass"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Datos inválidos"));
    }

    @Test
    @DisplayName("GlobalExceptionHandler no expone mensajes internos en 500 y mapea integridad a 409")
    void exceptionHandler_noFiltraInternos() throws Exception {
        when(loteService.listarTodos(null)).thenThrow(new RuntimeException("SQL SELECT * FROM secret_table"));

        mockMvc.perform(get("/api/v1/lotes").with(httpBasic("jefe", "test-admin-pass")))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detalle", not(containsString("secret_table"))));

        when(loteService.ajustarStock(1L, 1)).thenThrow(new DataIntegrityViolationException("fk_lv_lote"));

        mockMvc.perform(patch("/api/v1/lotes/1/stock")
                        .with(httpBasic("jefe", "test-admin-pass"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\": 1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Conflicto de integridad"));
    }

    @Test
    @DisplayName("CAJERO recibe 403 en PUT y DELETE de lotes; ADMIN recibe 400 con cantidad negativa")
    void editarYEliminarLote_reglasDeSeguridadYValidacion() throws Exception {
        String bodyValido = "{\"productoId\":1,\"codigo\":\"LOT-X\",\"cantidad\":5,\"fechaVencimiento\":\"2027-01-01\"}";

        mockMvc.perform(put("/api/v1/lotes/1")
                        .with(httpBasic("operador", "test-cajero-pass"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyValido))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/lotes/1")
                        .with(httpBasic("operador", "test-cajero-pass")))
                .andExpect(status().isForbidden());

        String bodyInvalido = "{\"productoId\":1,\"codigo\":\"\",\"cantidad\":-1,\"fechaVencimiento\":\"2027-01-01\"}";
        mockMvc.perform(put("/api/v1/lotes/1")
                        .with(httpBasic("jefe", "test-admin-pass"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyInvalido))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Datos inválidos"));
    }
}
