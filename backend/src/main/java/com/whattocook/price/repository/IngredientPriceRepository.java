package com.whattocook.price.repository;

import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IngredientPriceRepository extends JpaRepository<IngredientPrice, Long> {

    /** 재료·출처별 가장 최근 가격. 유니크 인덱스(ingredient_id, source, referenced_at)를 탄다. */
    Optional<IngredientPrice> findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(Long ingredientId,
                                                                                     PriceSource source);

    /**
     * 카테고리 평균용: 같은 카테고리·같은 기준 단위 재료(본인 제외)마다 현재 가격 한 건.
     * 재료별로 네이버 최신값을 먼저, 없으면 수동 시드 최신값을 고른다. 기준 단위가 다르면 단위당 가격을 섞을 수 없어 거른다.
     */
    @Query(value = """
            select distinct on (ip.ingredient_id) ip.*
            from ingredient_price ip
            join ingredient i on i.id = ip.ingredient_id
            where i.category = :category and i.base_unit = :baseUnit and ip.ingredient_id <> :excludeIngredientId
            order by ip.ingredient_id,
                     case when ip.source = 'NAVER_SHOPPING' then 0 else 1 end,
                     ip.referenced_at desc
            """, nativeQuery = true)
    List<IngredientPrice> findCurrentPricesInCategory(@Param("category") String category,
                                                      @Param("baseUnit") String baseUnit,
                                                      @Param("excludeIngredientId") Long excludeIngredientId);
}
