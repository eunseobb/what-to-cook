package com.whattocook.price.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.price.service.IngredientPriceResolver.ResolvedPrice;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class IngredientPriceResolverTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 6, 0);

    private final IngredientPriceRepository priceRepository = mock(IngredientPriceRepository.class);
    private final IngredientPriceResolver resolver = new IngredientPriceResolver(priceRepository);

    private final Ingredient onion = ingredient(1L, false);

    private static Ingredient ingredient(Long id, boolean pantryStaple) {
        Ingredient ingredient = Ingredient.builder().name("재료" + id).category(IngredientCategory.VEGETABLE)
                .baseUnit("g").pantryStaple(pantryStaple).build();
        ReflectionTestUtils.setField(ingredient, "id", id);
        return ingredient;
    }

    private void latest(Long id, PriceSource source, String price, LocalDateTime at) {
        given(priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(id, source))
                .willReturn(Optional.of(new IngredientPrice(ingredient(id, false), new BigDecimal(price), at, source)));
    }

    @Test
    @DisplayName("네이버 쇼핑 최신값이 있으면 그것을 쓰고 대체값이 아니다")
    void naverFirst() {
        latest(1L, PriceSource.NAVER_SHOPPING, "3.5", AT);
        latest(1L, PriceSource.MANUAL, "9", AT.minusDays(1));

        ResolvedPrice price = resolver.resolve(onion).orElseThrow();

        assertThat(price.pricePerBaseUnit()).isEqualByComparingTo("3.5");
        assertThat(price.source()).isEqualTo(PriceSource.NAVER_SHOPPING);
        assertThat(price.referencedAt()).isEqualTo(AT);
        assertThat(price.fallback()).isFalse();
    }

    @Test
    @DisplayName("네이버 값이 없으면 수동 시드 최신값을 대체값으로 쓰고 카테고리 평균은 보지 않는다")
    void manualSeedFallback() {
        latest(1L, PriceSource.MANUAL, "4", AT.toLocalDate().atStartOfDay());

        ResolvedPrice price = resolver.resolve(onion).orElseThrow();

        assertThat(price.source()).isEqualTo(PriceSource.MANUAL);
        assertThat(price.referencedAt()).isEqualTo(AT.toLocalDate().atStartOfDay());
        assertThat(price.fallback()).isTrue();
        verify(priceRepository, never()).findCurrentPricesInCategory(any(), any(), any());
    }

    @Test
    @DisplayName("둘 다 없으면 같은 카테고리·기준 단위 평균을 쓰고, 기준 시각은 가장 오래된 값이다")
    void categoryAverageFallback() {
        given(priceRepository.findCurrentPricesInCategory("VEGETABLE", "g", 1L)).willReturn(List.of(
                new IngredientPrice(ingredient(2L, false), new BigDecimal("2"), AT, PriceSource.NAVER_SHOPPING),
                new IngredientPrice(ingredient(3L, false), new BigDecimal("3"), AT.minusDays(3), PriceSource.MANUAL),
                new IngredientPrice(ingredient(4L, false), new BigDecimal("3"), AT.minusDays(1), PriceSource.MANUAL)));

        ResolvedPrice price = resolver.resolve(onion).orElseThrow();

        assertThat(price.pricePerBaseUnit()).isEqualByComparingTo("2.6667");
        assertThat(price.source()).isEqualTo(PriceSource.CATEGORY_AVERAGE);
        assertThat(price.referencedAt()).isEqualTo(AT.minusDays(3));
        assertThat(price.fallback()).isTrue();
    }

    @Test
    @DisplayName("카테고리에도 가격이 없으면 비어 있다")
    void noPrice() {
        given(priceRepository.findCurrentPricesInCategory("VEGETABLE", "g", 1L)).willReturn(List.of());

        assertThat(resolver.resolve(onion)).isEmpty();
    }

    @Test
    @DisplayName("기본 양념은 카테고리 평균으로 채우지 않는다 (물처럼 일부러 가격을 두지 않은 재료)")
    void pantryStapleSkipsCategoryAverage() {
        assertThat(resolver.resolve(ingredient(5L, true))).isEmpty();
        verify(priceRepository, never()).findCurrentPricesInCategory(any(), any(), any());
    }
}
