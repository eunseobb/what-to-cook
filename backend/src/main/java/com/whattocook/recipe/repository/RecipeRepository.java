package com.whattocook.recipe.repository;

import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.RecipeStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;

public interface RecipeRepository extends JpaRepository<Recipe, Long>, RecipeRepositoryCustom {

    Optional<Recipe> findByIdAndStatus(Long id, RecipeStatus status);

    /** 주어진 레시피 중 사용자의 알레르기 재료가 든 레시피 ID. 순위 스냅샷 페이지에 현재 알레르기 조건을 다시 적용할 때 쓴다. */
    @Query(value = """
            select distinct a.recipe_id
            from recipe_ingredient a
            join user_excluded_ingredient e on e.ingredient_id = a.ingredient_id
            where a.recipe_id in (:recipeIds) and e.user_id = :userId and e.type = 'ALLERGY'
            """, nativeQuery = true)
    List<Long> findRecipeIdsWithAllergy(@Param("userId") Long userId, @Param("recipeIds") List<Long> recipeIds);

    /** 행 잠금(SELECT ... FOR UPDATE)으로 조회한다. 같은 레시피 신고를 직렬화해 누적 수를 정확히 센다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Recipe r where r.id = :id")
    Optional<Recipe> findByIdForUpdate(@Param("id") Long id);

    /** 마이페이지 내 레시피. 작성자를 함께 가져와 목록 응답에서 추가 조회가 없다. */
    @EntityGraph(attributePaths = "author")
    List<Recipe> findByAuthorIdAndStatusAndIdLessThanOrderByIdDesc(Long authorId, RecipeStatus status, Long cursorId,
                                                                   Limit limit);

    boolean existsByIdAndStatus(Long id, RecipeStatus status);

    /** 같은 재료 집합으로 만든 AI 레시피 재사용(캐시 히트) 조회. recipe(ingredient_set_hash) 인덱스를 탄다. */
    List<Recipe> findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(String ingredientSetHash,
                                                                          RecipeSource source, RecipeStatus status);

    /** 비관적 락 방식 좋아요: SELECT ... FOR UPDATE로 레시피 행을 잡아 같은 레시피 요청을 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Recipe r where r.id = :id and r.status = :status")
    Optional<Recipe> findForUpdateByIdAndStatus(Long id, RecipeStatus status);

    @Modifying
    @Query("""
            update Recipe r set r.mainImageUrl = :imageUrl
            where r.author is null and r.title = :title
              and (r.mainImageUrl is null or r.mainImageUrl like concat(:seedImagePrefix, '%'))
              and coalesce(r.mainImageUrl, '') <> coalesce(:imageUrl, '')
            """)
    int syncSeedThumbnail(String title, String imageUrl, String seedImagePrefix);

    /** Redis에 모인 좋아요 증감분을 DB에 더한다. */
    @Modifying
    @Query("update Recipe r set r.likeCount = r.likeCount + :delta where r.id = :id")
    int addLikeCount(Long id, int delta);
}
