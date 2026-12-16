package com.whattocook.recipe.service;

import com.whattocook.global.common.CursorPageResponse;
import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.domain.RecipeStep;
import com.whattocook.recipe.domain.Tag;
import com.whattocook.recipe.dto.RecipeCreateRequest;
import com.whattocook.recipe.dto.RecipeDetailResponse;
import com.whattocook.recipe.dto.RecipeIngredientRequest;
import com.whattocook.recipe.dto.RecipeStepRequest;
import com.whattocook.recipe.dto.RecipeSummaryResponse;
import com.whattocook.recipe.dto.RecipeUpdateRequest;
import com.whattocook.recipe.domain.RecipeSort;
import com.whattocook.recipe.repository.RecipeCursor;
import com.whattocook.recipe.repository.RecipeListCondition;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recipe.repository.TagRepository;
import com.whattocook.recommendation.event.TasteSignal;
import com.whattocook.recommendation.event.TasteSignalEvent;
import com.whattocook.user.domain.ExclusionType;
import com.whattocook.user.repository.UserExcludedIngredientRepository;
import com.whattocook.user.repository.UserRepository;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 커뮤니티 레시피 CRUD. 조회는 게시 상태만, 수정·삭제는 작성자만 할 수 있다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RecipeService {

    private final RecipeRepository recipeRepository;
    private final TagRepository tagRepository;
    private final IngredientRepository ingredientRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final RecipeCache recipeCache;
    private final UserExcludedIngredientRepository excludedIngredientRepository;

    @Transactional
    public Long create(Long userId, RecipeCreateRequest request) {
        Recipe recipe = Recipe.builder()
                .author(userRepository.getReferenceById(userId))
                .source(RecipeSource.COMMUNITY)
                .title(request.title())
                .mainImageUrl(request.mainImageUrl())
                .difficulty(request.difficulty())
                .cookTimeMinutes(request.cookTimeMinutes())
                .servings(request.servings())
                .ingredients(toIngredients(request.ingredients()))
                .steps(toSteps(request.steps()))
                .tags(findTags(request.tagIds()))
                .build();
        Long recipeId = recipeRepository.save(recipe).getId();
        eventPublisher.publishEvent(new TasteSignalEvent(userId, recipeId, TasteSignal.UPLOAD));
        return recipeId;
    }

    /**
     * AI 레시피를 내 커뮤니티 레시피로 복사한다. 이후 편집은 일반 수정 API로 한다.
     * 원본 AI 레시피는 다른 사용자도 재사용하므로 건드리지 않는다.
     */
    @Transactional
    public Long forkAiRecipe(Long userId, Long recipeId) {
        Recipe source = findPublished(recipeId);
        if (source.getSource() != RecipeSource.AI_GENERATED) {
            throw new BusinessException(ErrorCode.NOT_AI_RECIPE);
        }
        Recipe copy = Recipe.builder()
                .author(userRepository.getReferenceById(userId))
                .source(RecipeSource.COMMUNITY)
                .title(source.getTitle())
                .mainImageUrl(source.getMainImageUrl())
                .difficulty(source.getDifficulty())
                .cookTimeMinutes(source.getCookTimeMinutes())
                .servings(source.getServings())
                .ingredients(source.getIngredients().stream()
                        .map(i -> new RecipeIngredient(i.getIngredient(), i.getQuantity(), i.getUnit())).toList())
                .steps(source.getSteps().stream().map(s -> new RecipeStep(s.getContent(), s.getImageUrl())).toList())
                .tags(source.getTags())
                .build();
        Long copyId = recipeRepository.save(copy).getId();
        eventPublisher.publishEvent(new TasteSignalEvent(userId, copyId, TasteSignal.UPLOAD));
        return copyId;
    }

    /**
     * 게시 중인 레시피만 캐시에 들어가므로 캐시 히트는 곧 게시 상태다.
     * SUPPORTS: 캐시 히트에서는 DB 커넥션을 잡지 않고, 미스에서는 영속성 컨텍스트가 열려 있어 지연 로딩이 된다.
     *
     * @param userId 로그인 사용자면 상세 조회를 취향 신호로 남긴다. 비로그인은 null
     */
    @Transactional(readOnly = true, propagation = Propagation.SUPPORTS)
    public RecipeDetailResponse get(Long recipeId, Long userId) {
        RecipeDetailResponse response = recipeCache.getDetail(recipeId).orElseGet(() -> {
            RecipeDetailResponse loaded = RecipeDetailResponse.from(findPublished(recipeId));
            recipeCache.putDetail(loaded);
            return loaded;
        });
        if (userId != null) {
            // shortcut: 같은 레시피를 다시 열 때마다 더한다, 새로고침 남용이 보이면 사용자·레시피별로 하루 1회만 센다.
            eventPublisher.publishEvent(new TasteSignalEvent(userId, recipeId, TasteSignal.VIEW));
        }
        return response;
    }

    /**
     * @param tagIds 모두 가진 레시피만 조회. 비어 있으면 필터 없음
     * @param days   최근 N일 안에 작성된 레시피만. null이면 기간 제한 없음
     * @param source 이 출처의 레시피만. null이면 전체
     * @param userId 로그인 사용자면 알레르기 재료가 든 레시피를 뺀다. 비로그인은 null
     * @param cursor 이전 페이지의 nextCursor. 첫 페이지는 null. 형식은 정렬마다 다르다({@link RecipeCursor}).
     */
    @Transactional(readOnly = true, propagation = Propagation.SUPPORTS)
    public CursorPageResponse<RecipeSummaryResponse> list(List<Long> tagIds, RecipeSort sort, Integer days,
                                                          RecipeSource source, Long userId, String cursor, int size) {
        // 모두가 같은 결과를 받는 인기순 첫 페이지만 캐시한다. 알레르기 필터가 걸리는 사용자는 결과가 달라 쓰지 않는다.
        boolean cacheable = sort == RecipeSort.POPULAR && cursor == null && (userId == null
                || !excludedIngredientRepository.existsByUserIdAndType(userId, ExclusionType.ALLERGY));
        String cacheKey = RecipeCache.popularKey(tagIds, days, source, size);
        if (cacheable) {
            Optional<CursorPageResponse<RecipeSummaryResponse>> cached = recipeCache.getPopular(cacheKey);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        RecipeListCondition condition = new RecipeListCondition(tagIds, sort,
                days == null ? null : LocalDateTime.now().minusDays(days), source, userId);
        List<RecipeSummaryResponse> fetched = recipeRepository.search(
                        condition, RecipeCursor.decode(cursor, condition.sort()), size + 1)
                .stream().map(RecipeSummaryResponse::from).toList();
        CursorPageResponse<RecipeSummaryResponse> page = CursorPageResponse.of(fetched, size,
                r -> new RecipeCursor(r.likeCount(), r.createdAt(), r.id()).encode(condition.sort()));
        if (cacheable) {
            recipeCache.putPopular(cacheKey, page);
        }
        return page;
    }

    @Transactional
    public void update(Long userId, Long recipeId, RecipeUpdateRequest request) {
        Recipe recipe = findOwned(userId, recipeId);
        if (request.title() != null) {
            recipe.changeTitle(request.title());
        }
        if (request.mainImageUrl() != null) {
            recipe.changeMainImageUrl(request.mainImageUrl().isEmpty() ? null : request.mainImageUrl());
        }
        if (request.difficulty() != null) {
            recipe.changeDifficulty(request.difficulty());
        }
        if (request.cookTimeMinutes() != null) {
            recipe.changeCookTimeMinutes(request.cookTimeMinutes());
        }
        if (request.servings() != null) {
            recipe.changeServings(request.servings());
        }
        if (request.ingredients() != null) {
            recipe.replaceIngredients(toIngredients(request.ingredients()));
        }
        if (request.steps() != null) {
            recipe.replaceSteps(toSteps(request.steps()));
        }
        if (request.tagIds() != null) {
            recipe.replaceTags(findTags(request.tagIds()));
        }
        recipeCache.evictDetail(recipeId);
    }

    @Transactional
    public void delete(Long userId, Long recipeId) {
        findOwned(userId, recipeId).delete();
        recipeCache.evictDetail(recipeId);
    }

    private Recipe findPublished(Long recipeId) {
        return recipeRepository.findByIdAndStatus(recipeId, RecipeStatus.PUBLISHED)
                .orElseThrow(() -> new BusinessException(ErrorCode.RECIPE_NOT_FOUND));
    }

    private Recipe findOwned(Long userId, Long recipeId) {
        Recipe recipe = findPublished(recipeId);
        if (!recipe.isWrittenBy(userId)) {
            throw new BusinessException(ErrorCode.NOT_RECIPE_AUTHOR);
        }
        return recipe;
    }

    private List<RecipeIngredient> toIngredients(List<RecipeIngredientRequest> requests) {
        List<Long> ids = requests.stream().map(RecipeIngredientRequest::ingredientId).toList();
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new BusinessException(ErrorCode.DUPLICATE_RECIPE_INGREDIENT);
        }
        Map<Long, Ingredient> byId = ingredientRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Ingredient::getId, Function.identity()));
        if (byId.size() != ids.size()) {
            throw new BusinessException(ErrorCode.RECIPE_INGREDIENT_NOT_FOUND);
        }
        return requests.stream()
                .map(r -> new RecipeIngredient(byId.get(r.ingredientId()), r.quantity(), r.unit()))
                .toList();
    }

    private static List<RecipeStep> toSteps(List<RecipeStepRequest> requests) {
        return requests.stream().map(r -> new RecipeStep(r.content(), r.imageUrl())).toList();
    }

    private List<Tag> findTags(List<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return List.of();
        }
        List<Long> distinctIds = tagIds.stream().distinct().toList();
        List<Tag> tags = tagRepository.findAllById(distinctIds);
        if (tags.size() != distinctIds.size()) {
            throw new BusinessException(ErrorCode.RECIPE_TAG_NOT_FOUND);
        }
        return tags;
    }
}
