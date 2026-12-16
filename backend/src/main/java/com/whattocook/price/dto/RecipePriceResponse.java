package com.whattocook.price.dto;

import com.whattocook.price.domain.PriceSource;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 레시피 예상 금액. 금액은 원 단위로 반올림한 근사치이며 화면에는 "약 ○○원"으로 보여준다.
 *
 * @param totalPrice    전체 재료비. 가격을 계산할 수 있는 재료만 더한다.
 * @param missingPrice  부족한 재료 구매비. 보유 재료와 기본 양념(isPantryStaple)을 뺀 재료만 더한다.
 * @param unpricedCount 가격 정보가 없거나 분량을 환산하지 못해 계산에서 뺀 재료 수
 * @param referencedAt  계산에 쓴 가격 중 가장 오래된 기준 시각(KST). 계산한 재료가 없으면 null
 * @param sources       계산에 쓴 가격의 출처
 */
public record RecipePriceResponse(
        long totalPrice,
        long missingPrice,
        int unpricedCount,
        LocalDateTime referencedAt,
        List<PriceSource> sources,
        List<IngredientPriceItem> ingredients) {

    /**
     * @param price        이 레시피 분량의 예상 금액(원). status가 PRICED가 아니면 null
     * @param source       가격 출처. 가격이 없으면 null
     * @param referencedAt 가격 기준 시각(KST). 가격이 없으면 null
     */
    public record IngredientPriceItem(
            Long ingredientId,
            String name,
            boolean owned,
            boolean pantryStaple,
            Status status,
            Long price,
            PriceSource source,
            LocalDateTime referencedAt) {
    }

    public enum Status {
        PRICED,        // 계산함
        NO_PRICE,      // 가격 정보 없음
        UNCONVERTIBLE  // 분량이 없거나("약간") 환산표에 없는 단위
    }
}
