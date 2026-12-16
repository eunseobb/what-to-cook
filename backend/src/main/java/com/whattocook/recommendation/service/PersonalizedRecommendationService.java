package com.whattocook.recommendation.service;

import com.whattocook.global.common.CursorPageResponse;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.dto.RecipeSummaryResponse;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recommendation.dto.PersonalizedRecipeResponse;
import com.whattocook.recommendation.repository.PersonalizedRecommendationRepository;
import com.whattocook.recommendation.repository.PersonalizedRecommendationRepository.TasteCandidate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재료 입력 없는 "내 취향 추천". 점수 = 취향 점수 × w2 + 인기도 × w3 (가중치는 재료 기반 추천 설정을 그대로 쓴다).
 * 취향·인기도는 후보 안에서 최댓값으로 나눠 0~1로 맞춘다. 알레르기 재료는 후보 조회에서 하드 필터로 뺀다.
 * 취향 점수에는 온보딩 선호 태그와 행동 기반 가중치(F3-2)가 함께 들어간다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PersonalizedRecommendationService {

    private final PersonalizedRecommendationRepository personalizedRepository;
    private final RecipeRepository recipeRepository;
    private final RecommendationProperties properties;
    private final RankingSnapshotStore snapshotStore;

    /**
     * 첫 페이지는 순위를 새로 매겨 스냅샷으로 저장하고, 다음 페이지는 스냅샷을 이어서 자른다({@link RankingSnapshotStore}).
     *
     * @param cursor 이전 페이지의 nextCursor (스냅샷 안의 순위 오프셋, 첫 페이지는 null)
     */
    public CursorPageResponse<PersonalizedRecipeResponse> recommend(Long userId, String cursor, int size) {
        String snapshotKey = "personalized:" + userId;
        int offset = cursor == null ? 0 : Integer.parseInt(cursor);
        Optional<List<RankedRecipe>> snapshot = cursor == null ? Optional.empty()
                : snapshotStore.load(snapshotKey, RankedRecipe.class);
        List<RankedRecipe> ranked = snapshot.orElseGet(() -> score(userId));
        boolean hasNext = ranked.size() > offset + size;
        if (snapshot.isEmpty() && hasNext) {
            snapshotStore.save(snapshotKey, ranked);
        }

        List<RankedRecipe> page = ranked.subList(Math.min(offset, ranked.size()), Math.min(offset + size, ranked.size()));
        // 스냅샷 이후 삭제·숨김된 레시피는 뺀다.
        List<Long> pageIds = page.stream().map(RankedRecipe::recipeId).toList();
        Map<Long, Recipe> recipeById = recipeRepository.findAllById(pageIds)
                .stream().filter(r -> r.getStatus() == RecipeStatus.PUBLISHED)
                .collect(Collectors.toMap(Recipe::getId, Function.identity()));
        // 스냅샷 이후 알레르기를 추가했거나 레시피 재료가 바뀌었어도 알레르기 하드 필터는 지킨다.
        if (snapshot.isPresent() && !pageIds.isEmpty()) {
            recipeRepository.findRecipeIdsWithAllergy(userId, pageIds).forEach(recipeById::remove);
        }
        List<PersonalizedRecipeResponse> items = page.stream()
                .filter(r -> recipeById.containsKey(r.recipeId()))
                .map(r -> new PersonalizedRecipeResponse(RecipeSummaryResponse.from(recipeById.get(r.recipeId())), r.score()))
                .toList();
        return new CursorPageResponse<>(items, hasNext ? String.valueOf(offset + size) : null, hasNext);
    }

    private List<RankedRecipe> score(Long userId) {
        List<TasteCandidate> candidates = personalizedRepository.findTasteCandidates(userId,
                properties.behaviorHalfLife().toSeconds(), properties.candidateLimit());
        Map<Long, Recipe> recipeById = recipeRepository.findAllById(
                        candidates.stream().map(TasteCandidate::getRecipeId).toList()).stream()
                .collect(Collectors.toMap(Recipe::getId, Function.identity()));
        List<TasteCandidate> present = candidates.stream().filter(c -> recipeById.containsKey(c.getRecipeId())).toList();

        double maxTaste = present.stream().mapToDouble(TasteCandidate::getTasteScore).max().orElse(0);
        double maxLikes = present.stream().mapToInt(c -> recipeById.get(c.getRecipeId()).getLikeCount()).max().orElse(0);

        return present.stream()
                .map(c -> {
                    Recipe recipe = recipeById.get(c.getRecipeId());
                    double taste = maxTaste > 0 ? c.getTasteScore() / maxTaste : 0;
                    // 재료 기반 추천과 같이 좋아요 수는 로그로 눌러 소수 레시피가 독식하지 않게 한다.
                    double popularity = maxLikes > 0 ? Math.log1p(recipe.getLikeCount()) / Math.log1p(maxLikes) : 0;
                    return new RankedRecipe(recipe.getId(),
                            taste * properties.tasteWeight() + popularity * properties.popularityWeight());
                })
                .sorted(Comparator.comparingDouble(RankedRecipe::score).reversed()
                        .thenComparing(RankedRecipe::recipeId, Comparator.reverseOrder()))
                .toList();
    }

    /** 순위 스냅샷 항목. 레시피 내용은 페이지마다 DB에서 읽는다. */
    record RankedRecipe(long recipeId, double score) {
    }
}
