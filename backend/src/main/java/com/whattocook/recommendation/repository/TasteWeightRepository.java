package com.whattocook.recommendation.repository;

import com.whattocook.recipe.domain.Recipe;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 태그별 취향 가중치 = 온보딩 선호 태그 가중치 + 반감기로 감쇠한 행동 가중치(F3-2).
 * 감쇠는 저장된 값과 updated_at으로 계산하므로 주기적으로 전체를 갱신하는 배치가 필요 없다.
 */
public interface TasteWeightRepository extends Repository<Recipe, Long> {

    /** 태그별 취향 가중치 (tag_id, weight). 다른 네이티브 쿼리에 서브쿼리로 끼워 쓴다. 파라미터: :userId, :halfLifeSeconds */
    String TASTE_WEIGHTS = """
            select tag_id, sum(weight) as weight
            from (select tag_id, weight from user_preference_tag where user_id = :userId
                  union all
                  select tag_id, weight * power(0.5, cast(extract(epoch from (localtimestamp - updated_at)) as double precision)
                                                     / :halfLifeSeconds)
                  from user_behavior_tag_weight where user_id = :userId) w
            group by tag_id
            """;

    @Query(value = "select t.tag_id as tagId, t.weight as weight from (" + TASTE_WEIGHTS + ") t", nativeQuery = true)
    List<TagWeight> findTasteWeights(@Param("userId") Long userId, @Param("halfLifeSeconds") double halfLifeSeconds);

    /**
     * 레시피의 모든 태그에 delta를 더한다. 기존 값은 마지막 갱신 뒤 흐른 시간만큼 감쇠시킨 뒤 더한다.
     * 한 문장 upsert라 같은 사용자의 동시 이벤트도 유실 없이 쌓인다.
     */
    @Modifying
    @Query(value = """
            insert into user_behavior_tag_weight (user_id, tag_id, weight, updated_at)
            select :userId, rt.tag_id, :delta, localtimestamp from recipe_tag rt where rt.recipe_id = :recipeId
            on conflict (user_id, tag_id) do update
            set weight = user_behavior_tag_weight.weight
                         * power(0.5, cast(extract(epoch from (excluded.updated_at - user_behavior_tag_weight.updated_at))
                                           as double precision) / :halfLifeSeconds)
                         + excluded.weight,
                updated_at = excluded.updated_at
            """, nativeQuery = true)
    int addWeight(@Param("userId") Long userId, @Param("recipeId") Long recipeId, @Param("delta") double delta,
                  @Param("halfLifeSeconds") double halfLifeSeconds);

    interface TagWeight {
        Long getTagId();

        double getWeight();
    }
}
