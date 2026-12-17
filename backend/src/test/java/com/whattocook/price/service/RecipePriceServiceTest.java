package com.whattocook.price.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.dto.RecipePriceResponse;
import com.whattocook.price.dto.RecipePriceResponse.Status;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.repository.RecipeRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RecipePriceServiceTest {

    @Mock
    private RecipeRepository recipeRepository;
    @Mock
    private IngredientPriceRepository priceRepository;
    @Mock
    private IngredientPriceCache priceCache;

    @InjectMocks
    private RecipePriceService recipePriceService;

    private static final LocalDateTime MORNING = LocalDateTime.of(2026, 12, 16, 6, 0);
    private static final LocalDateTime EVENING = LocalDateTime.of(2026, 12, 15, 18, 0);

    private final Ingredient greenOnion = withId(Ingredient.builder().name("대파").category(IngredientCategory.VEGETABLE)
            .baseUnit("g").unitConversions(Map.of("대", new BigDecimal("100"))).build(), 1L);
    private final Ingredient pork = withId(Ingredient.builder().name("돼지고기").category(IngredientCategory.MEAT)
            .baseUnit("g").build(), 2L);
    private final Ingredient soySauce = withId(Ingredient.builder().name("간장").category(IngredientCategory.SEASONING)
            .baseUnit("ml").pantryStaple(true).unitConversions(Map.of("큰술", new BigDecimal("15"))).build(), 3L);
    private final Ingredient egg = withId(Ingredient.builder().name("달걀").category(IngredientCategory.DAIRY_EGG)
            .baseUnit("개").build(), 4L);
    private final Ingredient salt = withId(Ingredient.builder().name("소금").category(IngredientCategory.SEASONING)
            .baseUnit("g").pantryStaple(true).build(), 5L);

    @Test
    @DisplayName("분량을 기준 단위로 환산해 전체 재료비를, 보유 재료·기본 양념을 빼고 부족한 재료 구매비를 계산한다")
    void calculate() {
        givenRecipe(List.of(
                new RecipeIngredient(greenOnion, new BigDecimal("0.5"), "대"), // 50g × 20원 = 1,000원
                new RecipeIngredient(pork, new BigDecimal("300"), "g"),       // 300g × 15.5원 = 4,650원 (보유)
                new RecipeIngredient(soySauce, new BigDecimal("1"), "큰술")));  // 15ml × 3.3원 = 49.5원 (기본 양념)
        given(priceCache.get(1L)).willReturn(Optional.of(snapshot("20", MORNING)));
        given(priceCache.get(2L)).willReturn(Optional.of(snapshot("15.5", EVENING)));
        given(priceCache.get(3L)).willReturn(Optional.of(snapshot("3.3", MORNING)));

        RecipePriceResponse response = recipePriceService.calculate(9L, List.of(2L));

        assertThat(response.totalPrice()).isEqualTo(5700);   // 5,699.5 → 반올림
        assertThat(response.missingPrice()).isEqualTo(1000);
        assertThat(response.unpricedCount()).isZero();
        assertThat(response.referencedAt()).isEqualTo(EVENING);
        assertThat(response.sources()).containsExactly(PriceSource.NAVER_SHOPPING);
        assertThat(response.ingredients()).extracting(RecipePriceResponse.IngredientPriceItem::price)
                .containsExactly(1000L, 4650L, 50L);
        assertThat(response.ingredients().get(1).owned()).isTrue();
        verify(priceRepository, never()).findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(anyLong(), any());
    }

    @Test
    @DisplayName("가격이 없거나 분량을 환산하지 못한 재료는 계산에서 빼고 개수와 상태로 알린다")
    void excludeUnpriced() {
        givenRecipe(List.of(
                new RecipeIngredient(greenOnion, new BigDecimal("1"), "대"),
                new RecipeIngredient(egg, new BigDecimal("2"), "개"),      // 가격 없음
                new RecipeIngredient(pork, new BigDecimal("1"), "근"),     // 환산표에 없는 단위
                new RecipeIngredient(salt, null, null)));                // 약간
        given(priceCache.get(1L)).willReturn(Optional.of(snapshot("20", MORNING)));
        given(priceCache.get(4L)).willReturn(Optional.empty());
        given(priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(4L, PriceSource.NAVER_SHOPPING))
                .willReturn(Optional.empty());

        RecipePriceResponse response = recipePriceService.calculate(9L, null);

        assertThat(response.totalPrice()).isEqualTo(2000);
        assertThat(response.missingPrice()).isEqualTo(2000);
        assertThat(response.unpricedCount()).isEqualTo(3);
        assertThat(response.ingredients()).extracting(RecipePriceResponse.IngredientPriceItem::status)
                .containsExactly(Status.PRICED, Status.NO_PRICE, Status.UNCONVERTIBLE, Status.UNCONVERTIBLE);
        verify(priceCache, never()).get(2L);
    }

    @Test
    @DisplayName("캐시에 없으면 DB의 최신 네이버 쇼핑 가격을 쓰고 캐시를 채운다")
    void fallbackToDb() {
        givenRecipe(List.of(new RecipeIngredient(egg, new BigDecimal("2"), "개")));
        given(priceCache.get(4L)).willReturn(Optional.empty());
        given(priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(4L, PriceSource.NAVER_SHOPPING))
                .willReturn(Optional.of(new IngredientPrice(egg, new BigDecimal("350"), MORNING,
                        PriceSource.NAVER_SHOPPING)));

        RecipePriceResponse response = recipePriceService.calculate(9L, List.of());

        assertThat(response.totalPrice()).isEqualTo(700);
        assertThat(response.referencedAt()).isEqualTo(MORNING);
        verify(priceCache).putIfAbsent(4L, new BigDecimal("350"), PriceSource.NAVER_SHOPPING, MORNING);
    }

    @Test
    @DisplayName("계산할 수 있는 재료가 없으면 0원과 기준 시각 null을 준다")
    void noPrices() {
        givenRecipe(List.of(new RecipeIngredient(salt, null, null)));

        RecipePriceResponse response = recipePriceService.calculate(9L, null);

        assertThat(response.totalPrice()).isZero();
        assertThat(response.referencedAt()).isNull();
        assertThat(response.sources()).isEmpty();
    }

    @Test
    @DisplayName("공개되지 않은 레시피는 찾을 수 없다")
    void recipeNotFound() {
        given(recipeRepository.findByIdAndStatus(9L, RecipeStatus.PUBLISHED)).willReturn(Optional.empty());

        assertThatThrownBy(() -> recipePriceService.calculate(9L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.RECIPE_NOT_FOUND);
    }

    private void givenRecipe(List<RecipeIngredient> ingredients) {
        Recipe recipe = withId(Recipe.builder().source(RecipeSource.COMMUNITY).title("파돼지볶음")
                .difficulty(Difficulty.EASY).cookTimeMinutes(10).servings(2)
                .ingredients(ingredients).steps(List.of()).build(), 9L);
        given(recipeRepository.findByIdAndStatus(9L, RecipeStatus.PUBLISHED)).willReturn(Optional.of(recipe));
    }

    private static PriceSnapshot snapshot(String pricePerBaseUnit, LocalDateTime referencedAt) {
        return new PriceSnapshot(new BigDecimal(pricePerBaseUnit), PriceSource.NAVER_SHOPPING, referencedAt);
    }

    private static <T> T withId(T entity, Long id) {
        ReflectionTestUtils.setField(entity, "id", id);
        return entity;
    }
}
