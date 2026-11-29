package com.api.supermercado.service;

import com.api.supermercado.dto.request.CrearCategoriaRequest;
import com.api.supermercado.dto.response.CategoriaResponse;
import com.api.supermercado.exception.RecursoNoEncontradoException;
import com.api.supermercado.model.CategoriaEntity;
import com.api.supermercado.repository.CategoriaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class CategoriaService {

    private final CategoriaRepository categoriaRepository;

    public CategoriaService(CategoriaRepository categoriaRepository) {
        this.categoriaRepository = categoriaRepository;
    }

    public CategoriaResponse toResponse(CategoriaEntity c) {
        return new CategoriaResponse(c.getId(), c.getNombre());
    }

    public List<CategoriaResponse> listar() {
        return categoriaRepository.findAll().stream().map(this::toResponse).toList();
    }

    public CategoriaResponse obtenerPorId(Long id) {
        return categoriaRepository.findById(id)
                .map(this::toResponse)
                .orElseThrow(() -> new RecursoNoEncontradoException("Categoría no encontrada: " + id));
    }

    @Transactional
    public CategoriaResponse crear(CrearCategoriaRequest request) {
        CategoriaEntity c = CategoriaEntity.builder().nombre(request.nombre()).build();
        return toResponse(categoriaRepository.save(c));
    }
}
