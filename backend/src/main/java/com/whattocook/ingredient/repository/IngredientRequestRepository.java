package com.whattocook.ingredient.repository;

import com.whattocook.ingredient.domain.IngredientRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface IngredientRequestRepository extends JpaRepository<IngredientRequest, Long> {

    /** 같은 사용자가 같은 이름을 이미 요청했으면 아무것도 하지 않는다. 동시 요청이 와도 한 행만 남는다. */
    @Modifying
    @Query(value = """
            INSERT INTO ingredient_request (user_id, name, normalized_name, created_at)
            VALUES (:userId, :name, :normalizedName, NOW())
            ON CONFLICT (user_id, normalized_name) DO NOTHING""", nativeQuery = true)
    int insertIfAbsent(Long userId, String name, String normalizedName);
}
