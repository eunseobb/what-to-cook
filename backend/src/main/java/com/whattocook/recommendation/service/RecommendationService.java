package com.whattocook.recommendation.service;

import com.whattocook.global.common.CursorPageResponse;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.service.IngredientNormalizationService;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.dto.RecipeSummaryResponse;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recommendation.dto.RecommendationQuery;
import com.whattocook.recommendation.dto.RecommendationRequest;
import com.whattocook.recommendation.dto.RecommendedRecipeResponse;
import com.whattocook.recommendation.repository.RecommendationRepository;
import com.whattocook.recommendation.repository.RecommendationRepository.MatchCandidate;
import com.whattocook.recommendation.repository.TasteWeightRepository;
import com.whattocook.recommendation.repository.TasteWeightRepository.TagWeight;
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
 * 재료 기반 커뮤니티 레시피 추천.
 * 정렬 점수 = 일치율 × w1 + 취향 점수 × w2 + 인기도 × w3. 취향·인기도는 후보 안에서 최댓값으로 나눠 0~1로 맞춘다.
 * 알레르기 재료는 후보 조회에서 하드 필터로 빼고, 비선호 재료는 점수에 쓰지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RecommendationService {

    private final IngredientNormalizationService normalizationService;
    private final RecommendationRepository recommendationRepository;
    private final RecipeRepository recipeRepository;
    private final TasteWeightRepository tasteWeightRepository;
    private final RecommendationProperties properties;
    private final RankingSnapshotStore snapshotStore;

    public CursorPageResponse<RecommendedRecipeResponse> recommend(Long userId, RecommendationRequest request) {
        List<Long> ownedIds = normalizationService.normalize(request.ingredients()).matched().stream()
                .map(Ingredient::getId).toList();
        return rank(userId, ownedIds, List.of(), request.cursor(), request.size());
    }

    /** 쿼리스트링 추천. 재료가 이미 표준 재료 ID라 정규화 없이 POST와 같은 점수·필터를 쓴다. */
    public CursorPageResponse<RecommendedRecipeResponse> recommend(Long userId, RecommendationQuery query) {
        return rank(userId, query.ingredient().stream().distinct().toList(),
                query.tag().stream().distinct().toList(), query.cursor(), query.size());
    }

    /**
     * 첫 페이지(cursor 없음)는 순위를 새로 매겨 스냅샷으로 저장하고, 다음 페이지는 스냅샷을 이어서 자른다.
     * 커서는 스냅샷 안의 순위 오프셋이다. 스냅샷이 만료됐으면 순위를 새로 매겨 같은 오프셋부터 준다.
     * shortcut: 같은 사용자가 같은 조건의 첫 페이지를 동시에 다시 열면 스냅샷이 덮여 이전 커서가 새 순위를 읽는다, 문제가 되면 커서에 스냅샷 ID를 넣는다.
     *
     * @param tagIds 중복 없는 필터 태그 ID. 모두 가진 레시피만 남긴다
     */
    private CursorPageResponse<RecommendedRecipeResponse> rank(Long userId, List<Long> ownedIds, List<Long> tagIds,
                                                              String cursor, int size) {
        if (ownedIds.isEmpty()) {
            return new CursorPageResponse<>(List.of(), null, false);
        }
        String snapshotKey = "ingredient:" + (userId == null ? "anon" : userId) + ":" + join(ownedIds) + ":" + join(tagIds);
        int offset = cursor == null ? 0 : Integer.parseInt(cursor);
        Optional<List<RankedRecipe>> snapshot = cursor == null ? Optional.empty()
                : snapshotStore.load(snapshotKey, RankedRecipe.class);
        List<RankedRecipe> ranked = snapshot.orElseGet(() -> score(userId, ownedIds, tagIds));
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
        if (snapshot.isPresent() && userId != null && !pageIds.isEmpty()) {
            recipeRepository.findRecipeIdsWithAllergy(userId, pageIds).forEach(recipeById::remove);
        }
        List<RecommendedRecipeResponse> items = page.stream()
                .filter(r -> recipeById.containsKey(r.recipeId()))
                .map(r -> new RecommendedRecipeResponse(RecipeSummaryResponse.from(recipeById.get(r.recipeId())),
                        r.matchedCount(), r.requiredCount(), (double) r.matchedCount() / r.requiredCount(), r.score()))
                .toList();
        return new CursorPageResponse<>(items, hasNext ? String.valueOf(offset + size) : null, hasNext);
    }

    /** 후보 전체에 점수를 매겨 점수 내림차순(같으면 id 내림차순)으로 정렬한다. */
    private List<RankedRecipe> score(Long userId, List<Long> ownedIds, List<Long> tagIds) {
        List<MatchCandidate> candidates = recommendationRepository.findMatchCandidates(userId, ownedIds, tagIds,
                tagIds.size(), properties.candidateLimit());
        if (candidates.isEmpty()) {
            return List.of();
        }

        Map<Long, Recipe> recipeById = recipeRepository.findAllById(
                        candidates.stream().map(MatchCandidate::getRecipeId).toList()).stream()
                .collect(Collectors.toMap(Recipe::getId, Function.identity()));
        Map<Long, Double> weightByTagId = tasteWeightRepository.findTasteWeights(userId,
                        properties.behaviorHalfLife().toSeconds()).stream()
                .collect(Collectors.toMap(TagWeight::getTagId, TagWeight::getWeight));

        List<MatchCandidate> present = candidates.stream().filter(c -> recipeById.containsKey(c.getRecipeId())).toList();
        Map<Long, Double> tasteById = present.stream().collect(Collectors.toMap(MatchCandidate::getRecipeId,
                c -> recipeById.get(c.getRecipeId()).getTags().stream()
                        .mapToDouble(t -> weightByTagId.getOrDefault(t.getId(), 0.0)).sum()));
        double maxTaste = tasteById.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        double maxLikes = present.stream().mapToInt(c -> recipeById.get(c.getRecipeId()).getLikeCount()).max().orElse(0);

        return present.stream()
                .map(c -> {
                    Recipe recipe = recipeById.get(c.getRecipeId());
                    double matchRate = (double) c.getMatchedCount() / c.getRequiredCount();
                    double taste = maxTaste > 0 ? tasteById.get(recipe.getId()) / maxTaste : 0;
                    // 좋아요 수는 소수 레시피에 몰리므로 로그로 눌러 일치율을 압도하지 않게 한다.
                    double popularity = maxLikes > 0 ? Math.log1p(recipe.getLikeCount()) / Math.log1p(maxLikes) : 0;
                    double score = matchRate * properties.matchWeight() + taste * properties.tasteWeight()
                            + popularity * properties.popularityWeight();
                    return new RankedRecipe(recipe.getId(), (int) c.getMatchedCount(), (int) c.getRequiredCount(), score);
                })
                .sorted(Comparator.comparingDouble(RankedRecipe::score).reversed()
                        .thenComparing(RankedRecipe::recipeId, Comparator.reverseOrder()))
                .toList();
    }

    private static String join(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    /** 순위 스냅샷 항목. 레시피 내용은 저장하지 않고 페이지마다 DB에서 읽어 스냅샷을 작게 둔다. */
    record RankedRecipe(long recipeId, int matchedCount, int requiredCount, double score) {
    }
}
