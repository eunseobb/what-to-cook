package com.whattocook.price.service;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.dto.RecipePriceResponse;
import com.whattocook.price.dto.RecipePriceResponse.IngredientPriceItem;
import com.whattocook.price.dto.RecipePriceResponse.Status;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.repository.RecipeRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 레시피 분량을 재료 기준 단위로 환산하고 최신 가격을 곱해 전체 재료비와 부족한 재료 구매비를 계산한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RecipePriceService {

    private final RecipeRepository recipeRepository;
    private final IngredientPriceRepository priceRepository;
    private final IngredientPriceCache priceCache;

    /** @param ownedIngredientIds 사용자가 가진 재료 id. 비어 있으면 모든 재료(기본 양념 제외)를 부족한 재료로 본다. */
    public RecipePriceResponse calculate(Long recipeId, Collection<Long> ownedIngredientIds) {
        Recipe recipe = recipeRepository.findByIdAndStatus(recipeId, RecipeStatus.PUBLISHED)
                .orElseThrow(() -> new BusinessException(ErrorCode.RECIPE_NOT_FOUND));
        Set<Long> owned = ownedIngredientIds == null ? Set.of() : new HashSet<>(ownedIngredientIds);

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal missing = BigDecimal.ZERO;
        LocalDateTime oldest = null;
        List<IngredientPriceItem> items = new ArrayList<>();
        // shortcut: 재료마다 환산표 조회와 Redis 조회가 한 번씩 나간다, 상세 조회 부하 테스트에서 병목이면 fetch join·파이프라인으로 묶는다.
        for (RecipeIngredient ri : recipe.getIngredients()) {
            Ingredient ingredient = ri.getIngredient();
            boolean isOwned = owned.contains(ingredient.getId());
            Optional<BigDecimal> amount = ingredient.toBaseUnitAmount(ri.getQuantity(), ri.getUnit());
            Optional<PriceSnapshot> price = amount.isEmpty() ? Optional.empty() : findLatestPrice(ingredient.getId());
            if (amount.isEmpty() || price.isEmpty()) {
                items.add(new IngredientPriceItem(ingredient.getId(), ingredient.getName(), isOwned,
                        ingredient.isPantryStaple(), amount.isEmpty() ? Status.UNCONVERTIBLE : Status.NO_PRICE,
                        null, null, null));
                continue;
            }
            PriceSnapshot snapshot = price.get();
            BigDecimal cost = amount.get().multiply(snapshot.pricePerBaseUnit());
            total = total.add(cost);
            if (!isOwned && !ingredient.isPantryStaple()) {
                missing = missing.add(cost);
            }
            if (oldest == null || snapshot.referencedAt().isBefore(oldest)) {
                oldest = snapshot.referencedAt();
            }
            items.add(new IngredientPriceItem(ingredient.getId(), ingredient.getName(), isOwned,
                    ingredient.isPantryStaple(), Status.PRICED, toWon(cost), snapshot.source(),
                    snapshot.referencedAt()));
        }
        int unpriced = (int) items.stream().filter(i -> i.status() != Status.PRICED).count();
        List<PriceSource> sources = items.stream().map(IngredientPriceItem::source).filter(Objects::nonNull)
                .distinct().sorted().toList();
        return new RecipePriceResponse(toWon(total), toWon(missing), unpriced, oldest, sources, items);
    }

    /**
     * 캐시 → DB 순으로 최신 네이버 쇼핑 가격을 찾는다. DB에서 찾으면 캐시를 채운다.
     * 가격이 없는 재료의 대체값(수동 시드·카테고리 평균)은 F4-2에서 붙인다.
     */
    private Optional<PriceSnapshot> findLatestPrice(Long ingredientId) {
        return priceCache.get(ingredientId).or(() -> priceRepository
                .findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(ingredientId, PriceSource.NAVER_SHOPPING)
                .map(p -> {
                    priceCache.putIfAbsent(ingredientId, p.getPricePerBaseUnit(), p.getSource(), p.getReferencedAt());
                    return new PriceSnapshot(p.getPricePerBaseUnit(), p.getSource(), p.getReferencedAt());
                }));
    }

    private static long toWon(BigDecimal amount) {
        return amount.setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
