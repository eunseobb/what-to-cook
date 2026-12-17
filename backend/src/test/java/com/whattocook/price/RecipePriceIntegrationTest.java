package com.whattocook.price;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.support.TestcontainersConfiguration;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 레시피 예상 금액: 비로그인 조회, 캐시 미스 시 DB 최신값과 캐시 채움, 캐시 히트를 실제 DB·Redis로 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RecipePriceIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private IngredientPriceRepository priceRepository;
    @Autowired
    private RecipeRepository recipeRepository;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private Ingredient greenOnion;
    private Ingredient egg;
    private Recipe recipe;

    @BeforeEach
    void setUp() {
        greenOnion = ingredientRepository.save(Ingredient.builder().name("가격테스트대파")
                .category(IngredientCategory.VEGETABLE).baseUnit("g")
                .unitConversions(Map.of("대", new BigDecimal("100"))).build());
        egg = ingredientRepository.save(Ingredient.builder().name("가격테스트달걀")
                .category(IngredientCategory.DAIRY_EGG).baseUnit("개").build());
        priceRepository.saveAll(List.of(
                new IngredientPrice(greenOnion, new BigDecimal("20"), LocalDateTime.of(2026, 12, 15, 18, 0),
                        PriceSource.NAVER_SHOPPING),
                new IngredientPrice(greenOnion, new BigDecimal("30"), LocalDateTime.of(2026, 12, 16, 6, 0),
                        PriceSource.NAVER_SHOPPING),
                new IngredientPrice(egg, new BigDecimal("350"), LocalDateTime.of(2026, 12, 16, 6, 0),
                        PriceSource.NAVER_SHOPPING)));
        recipe = recipeRepository.save(Recipe.builder().source(RecipeSource.COMMUNITY).title("파달걀볶음")
                .difficulty(Difficulty.EASY).cookTimeMinutes(10).servings(2)
                .ingredients(List.of(new RecipeIngredient(greenOnion, new BigDecimal("0.5"), "대"),
                        new RecipeIngredient(egg, new BigDecimal("2"), "개")))
                .steps(List.of()).build());
        deleteCache();
    }

    @AfterEach
    void tearDown() {
        deleteCache();
        recipeRepository.delete(recipe);
        priceRepository.deleteAll(priceRepository.findAll().stream()
                .filter(p -> List.of(greenOnion.getId(), egg.getId()).contains(p.getIngredient().getId())).toList());
        ingredientRepository.deleteAll(List.of(greenOnion, egg));
    }

    @Test
    @DisplayName("비로그인으로 조회하면 DB 최신 가격으로 계산하고 캐시를 채운다, 다음 조회는 캐시 값을 쓴다")
    void priceFromDbThenCache() throws Exception {
        mockMvc.perform(get("/api/recipes/{id}/price", recipe.getId()).param("ingredient", egg.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPrice").value(2200))   // 50g × 30원 + 2개 × 350원
                .andExpect(jsonPath("$.missingPrice").value(1500))
                .andExpect(jsonPath("$.unpricedCount").value(0))
                .andExpect(jsonPath("$.referencedAt").value("2026-12-16T06:00:00"))
                .andExpect(jsonPath("$.sources[0]").value("NAVER_SHOPPING"))
                .andExpect(jsonPath("$.ingredients[1].owned").value(true));
        assertThat(redisTemplate.opsForHash().get("price:ingredient:" + greenOnion.getId(), "pricePerBaseUnit"))
                .isEqualTo("30.0000");

        redisTemplate.opsForHash().put("price:ingredient:" + greenOnion.getId(), "pricePerBaseUnit", "40");
        mockMvc.perform(get("/api/recipes/{id}/price", recipe.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPrice").value(2700))
                .andExpect(jsonPath("$.missingPrice").value(2700));
    }

    @Test
    @DisplayName("없는 레시피는 404")
    void notFound() throws Exception {
        mockMvc.perform(get("/api/recipes/{id}/price", recipe.getId() + 10_000))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("R001"));
    }

    private void deleteCache() {
        redisTemplate.delete(List.of("price:ingredient:" + greenOnion.getId(), "price:ingredient:" + egg.getId()));
    }
}
