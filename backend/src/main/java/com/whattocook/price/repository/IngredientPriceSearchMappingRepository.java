package com.whattocook.price.repository;

import com.whattocook.price.domain.IngredientPriceSearchMapping;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface IngredientPriceSearchMappingRepository extends JpaRepository<IngredientPriceSearchMapping, Long> {

    /** 수집 대상 매핑을 재료·단위 환산과 함께 읽는다. 배치가 트랜잭션 밖에서 API를 부르므로 지연 로딩하지 않게 한 번에 가져온다. */
    @Query("select distinct m from IngredientPriceSearchMapping m join fetch m.ingredient i "
            + "left join fetch i.unitConversions where m.enabled = true order by m.ingredientId")
    List<IngredientPriceSearchMapping> findAllEnabledWithIngredient();
}
