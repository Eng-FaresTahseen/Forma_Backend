package com.ft.forma.repository.common;

import com.ft.forma.entity.common.AiModelPrice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AiModelPriceRepository extends JpaRepository<AiModelPrice, UUID> {
    List<AiModelPrice> findByProviderAndModelAndEnabledTrue(String provider, String model);
    boolean existsByProviderAndModelAndVersion(String provider, String model, String version);
}
