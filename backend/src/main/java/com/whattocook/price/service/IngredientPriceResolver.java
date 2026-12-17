package com.whattocook.price.service;

import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재료 하나의 기준 단위당 가격을 정한다: 네이버 쇼핑 최신값 → 수동 시드 최신값 → 카테고리 평균.
 * 수집 실패 시 마지막 값 유지는 수집 배치가 실패 재료를 저장하지 않는 것으로 이미 보장된다(최신값이 곧 마지막 성공값).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class IngredientPriceResolver {

    private final IngredientPriceRepository priceRepository;

    public Optional<ResolvedPrice> resolve(Ingredient ingredient) {
        Optional<ResolvedPrice> latest = latest(ingredient.getId(), PriceSource.NAVER_SHOPPING)
                .or(() -> latest(ingredient.getId(), PriceSource.MANUAL));
        // 기본 양념은 물처럼 일부러 가격을 두지 않은 재료가 있어 평균으로 채우지 않는다
        if (latest.isPresent() || ingredient.isPantryStaple()) {
            return latest;
        }
        return categoryAverage(ingredient);
    }

    private Optional<ResolvedPrice> latest(Long ingredientId, PriceSource source) {
        return priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(ingredientId, source)
                .map(p -> new ResolvedPrice(p.getPricePerBaseUnit(), p.getSource(), p.getReferencedAt()));
    }

    /** 기준 시각은 평균에 들어간 가격 중 가장 오래된 시각으로, 평균이 얼마나 오래된 값을 포함하는지 드러낸다. */
    private Optional<ResolvedPrice> categoryAverage(Ingredient ingredient) {
        List<IngredientPrice> prices = priceRepository.findCurrentPricesInCategory(
                ingredient.getCategory().name(), ingredient.getBaseUnit(), ingredient.getId());
        if (prices.isEmpty()) {
            return Optional.empty();
        }
        BigDecimal average = prices.stream().map(IngredientPrice::getPricePerBaseUnit)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(prices.size()), 4, RoundingMode.HALF_UP);
        LocalDateTime oldest = prices.stream().map(IngredientPrice::getReferencedAt)
                .min(Comparator.naturalOrder()).orElseThrow();
        return Optional.of(new ResolvedPrice(average, PriceSource.CATEGORY_AVERAGE, oldest));
    }

    /** 결정된 가격. 네이버 쇼핑 값이 아니면 대체값이다. */
    public record ResolvedPrice(BigDecimal pricePerBaseUnit, PriceSource source, LocalDateTime referencedAt) {

        public boolean fallback() {
            return source != PriceSource.NAVER_SHOPPING;
        }
    }
}
