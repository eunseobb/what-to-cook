package com.whattocook.price.repository;

import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IngredientPriceRepository extends JpaRepository<IngredientPrice, Long> {

    /** 재료·출처별 가장 최근 가격. 유니크 인덱스(ingredient_id, source, referenced_at)를 탄다. */
    Optional<IngredientPrice> findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(Long ingredientId,
                                                                                     PriceSource source);
}
