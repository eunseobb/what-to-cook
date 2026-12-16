package com.whattocook.price.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.price.client.NaverShoppingClient;
import com.whattocook.price.client.NaverShoppingItem;
import com.whattocook.price.client.NaverShoppingProperties;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.IngredientPriceSearchMapping;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.price.repository.IngredientPriceSearchMappingRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;

class NaverPriceCollectServiceTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 6, 0);

    private final IngredientPriceSearchMappingRepository mappingRepository =
            mock(IngredientPriceSearchMappingRepository.class);
    private final IngredientPriceRepository priceRepository = mock(IngredientPriceRepository.class);
    private final NaverShoppingClient client = mock(NaverShoppingClient.class);
    private final IngredientPriceCache priceCache = mock(IngredientPriceCache.class);

    private IngredientPriceSearchMapping onion;
    private IngredientPriceSearchMapping potato;

    @BeforeEach
    void setUp() {
        onion = mapping(1L, "양파");
        potato = mapping(2L, "감자");
        given(mappingRepository.findAllEnabledWithIngredient()).willReturn(List.of(onion, potato));
    }

    private NaverPriceCollectService service(String clientId, int maxIngredients) {
        return new NaverPriceCollectService(mappingRepository, priceRepository, client,
                new NaverShoppingProperties(clientId, "secret", "https://naver.test", 20, maxIngredients,
                        Duration.ZERO, 3, new BigDecimal("0.5")),
                priceCache);
    }

    private static IngredientPriceSearchMapping mapping(Long id, String name) {
        Ingredient ingredient = Ingredient.builder().name(name).category(IngredientCategory.VEGETABLE).baseUnit("g")
                .build();
        ReflectionTestUtils.setField(ingredient, "id", id);
        IngredientPriceSearchMapping mapping = new IngredientPriceSearchMapping(ingredient, name, null, null);
        ReflectionTestUtils.setField(mapping, "ingredientId", id);
        return mapping;
    }

    /** g당 가격이 perGram인 상품 3개 */
    private static List<NaverShoppingItem> items(String name, int perGram) {
        NaverShoppingItem item = new NaverShoppingItem(name + " 1kg", String.valueOf(perGram * 1000),
                "식품", "농산물", "채소", null, "1");
        return List.of(item, item, item);
    }

    private static IngredientPrice previous(IngredientPriceSearchMapping mapping, String price) {
        return new IngredientPrice(mapping.getIngredient(), new BigDecimal(price), AT.minusHours(12),
                PriceSource.NAVER_SHOPPING);
    }

    @Test
    @DisplayName("중앙값을 NAVER_SHOPPING·기준 시각으로 저장하고 Redis 캐시를 갱신한다")
    void savesAndCaches() {
        given(client.search("양파")).willReturn(items("양파", 3));
        given(client.search("감자")).willReturn(items("감자", 5));
        given(priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(1L, PriceSource.NAVER_SHOPPING))
                .willReturn(Optional.of(previous(onion, "2.5")));  // +20%: 허용

        NaverPriceCollectService.CollectResult result = service("id", 500).collect(AT);

        assertThat(result).isEqualTo(new NaverPriceCollectService.CollectResult(2, 0, 0));
        ArgumentCaptor<IngredientPrice> saved = ArgumentCaptor.forClass(IngredientPrice.class);
        verify(priceRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(p -> {
            assertThat(p.getSource()).isEqualTo(PriceSource.NAVER_SHOPPING);
            assertThat(p.getReferencedAt()).isEqualTo(AT);
        });
        assertThat(saved.getAllValues()).extracting(IngredientPrice::getPricePerBaseUnit)
                .containsExactly(new BigDecimal("3.0000"), new BigDecimal("5.0000"));
        verify(priceCache).put(1L, new BigDecimal("3.0000"), PriceSource.NAVER_SHOPPING, AT);
        verify(priceCache).put(2L, new BigDecimal("5.0000"), PriceSource.NAVER_SHOPPING, AT);
    }

    @Test
    @DisplayName("직전 값 대비 ±50%를 넘으면 저장과 캐시 갱신을 보류한다")
    void holdsLargeChange() {
        given(client.search("양파")).willReturn(items("양파", 3));
        given(client.search("감자")).willReturn(items("감자", 3));
        given(priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(1L, PriceSource.NAVER_SHOPPING))
                .willReturn(Optional.of(previous(onion, "1.9")));  // +58%
        given(priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(2L, PriceSource.NAVER_SHOPPING))
                .willReturn(Optional.of(previous(potato, "6.1")));  // -51%

        NaverPriceCollectService.CollectResult result = service("id", 500).collect(AT);

        assertThat(result).isEqualTo(new NaverPriceCollectService.CollectResult(0, 2, 0));
        verify(priceRepository, never()).save(any());
        verifyNoInteractions(priceCache);
    }

    @Test
    @DisplayName("한 재료의 API 실패나 유효 상품 부족은 건너뛰고 나머지 재료를 계속 수집한다")
    void continuesAfterFailure() {
        given(client.search("양파")).willThrow(new ResourceAccessException("timeout"));
        given(client.search("감자")).willReturn(items("감자", 5).subList(0, 2));

        NaverPriceCollectService.CollectResult result = service("id", 500).collect(AT);

        assertThat(result).isEqualTo(new NaverPriceCollectService.CollectResult(0, 0, 2));
        verify(client).search("감자");
        verify(priceRepository, never()).save(any());
    }

    @Test
    @DisplayName("한 번 실행에 수집할 재료 수 상한을 지킨다")
    void respectsMaxIngredients() {
        given(client.search("양파")).willReturn(items("양파", 3));

        service("id", 1).collect(AT);

        verify(client).search("양파");
        verify(client, never()).search("감자");
    }

    @Test
    @DisplayName("Client ID/Secret이 없으면 API를 부르지 않는다")
    void skipsWithoutCredentials() {
        assertThat(service("", 500).collect(AT)).isEqualTo(new NaverPriceCollectService.CollectResult(0, 0, 0));

        verifyNoInteractions(client, priceRepository);
    }
}
