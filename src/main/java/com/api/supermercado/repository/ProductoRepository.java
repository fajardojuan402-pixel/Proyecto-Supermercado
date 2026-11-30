package com.api.supermercado.repository;

import com.api.supermercado.model.ProductoEntity;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.lang.Nullable;

import java.util.List;
import java.util.Optional;

public interface ProductoRepository
        extends JpaRepository<ProductoEntity, Long>,
                JpaSpecificationExecutor<ProductoEntity> {

    @Override
    @EntityGraph(attributePaths = {"categoria", "lotes"})
    List<ProductoEntity> findAll(@Nullable Specification<ProductoEntity> spec, Sort sort);

    @EntityGraph(attributePaths = {"categoria", "lotes"})
    Optional<ProductoEntity> findWithDetallesById(Long id);
}
