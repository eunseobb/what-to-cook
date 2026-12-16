package com.whattocook.price.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.price.client.NaverShoppingItem;
import com.whattocook.price.domain.IngredientPriceSearchMapping;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NaverPriceCalculatorTest {

    private static final Ingredient ONION = Ingredient.builder()
            .name("양파").category(IngredientCategory.VEGETABLE).baseUnit("g")
            .unitConversions(Map.of("개", new BigDecimal("200")))
            .build();
    private static final IngredientPriceSearchMapping MAPPING =
            new IngredientPriceSearchMapping(ONION, "양파", "채소", "즙|분말");

    private static NaverShoppingItem item(String title, String lprice) {
        return new NaverShoppingItem(title, lprice, "식품", "농산물", "채소", "양파", "1");
    }

    @Test
    @DisplayName("상품명 용량을 기준 단위(g)로 환산해 g당 가격의 중앙값을 낸다 (kg·g·쉼표·<b> 태그·포장 단위)")
    void median() {
        List<NaverShoppingItem> items = List.of(
                item("<b>양파</b> 3kg", "6000"),     // 2.0
                item("햇 양파 1,500g", "4500"),      // 3.0
                item("국내산 양파 10개", "5000"),     // 2000g → 2.5
                item("양파 500G", "2000"));          // 4.0

        assertThat(NaverPriceCalculator.medianPricePerBaseUnit(items, MAPPING, 3))
                .contains(new BigDecimal("2.7500"));
    }

    @Test
    @DisplayName("묶음·제외 단어·카테고리 불일치·중고·용량 없음·가격 오류 상품은 거른다")
    void filters() {
        List<NaverShoppingItem> items = List.of(
                item("양파 1kg", "3000"),
                item("양파 2kg", "6000"),
                item("양파 1kg 1팩", "3000"),
                item("양파 1kg x 3팩", "100"),
                item("양파 1kg+1kg", "100"),
                item("양파 500g 2팩", "100"),
                item("양파 1kg 3개입", "100"),
                item("양파 1kg 10봉", "100"),
                item("양파 1kg 99999999999개", "100"),
                item("양파 선물 세트 1kg", "100"),
                item("양파즙 1L", "100"),
                new NaverShoppingItem("양파 1kg", "100", "식품", "가공식품", "소스", null, "1"),
                new NaverShoppingItem("양파 1kg", "100", "식품", "농산물", "채소", "양파", "4"),
                item("양파 특품", "100"),
                item("양파 1kg", "0"));

        assertThat(NaverPriceCalculator.medianPricePerBaseUnit(items, MAPPING, 3))
                .contains(new BigDecimal("3.0000"));
    }

    @Test
    @DisplayName("필터를 통과한 상품이 최소 표본보다 적으면 값을 내지 않는다")
    void notEnoughSamples() {
        List<NaverShoppingItem> items = List.of(item("양파 1kg", "3000"), item("양파 세트 1kg", "3000"));

        assertThat(NaverPriceCalculator.medianPricePerBaseUnit(items, MAPPING, 2)).isEmpty();
    }
}
