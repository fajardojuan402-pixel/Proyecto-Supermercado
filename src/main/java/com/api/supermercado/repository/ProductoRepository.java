package com.api.supermercado.repository;

import com.api.supermercado.model.ProductoEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ProductoRepository
        extends JpaRepository<ProductoEntity, Long>,
                JpaSpecificationExecutor<ProductoEntity> {
}
