package com.whattocook.global.seed;

import static org.assertj.core.api.Assertions.assertThat;

import com.whattocook.global.config.JpaConfig;
import com.whattocook.global.config.StorageProperties;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recipe.repository.TagRepository;
import com.whattocook.support.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.class, JpaConfig.class})
class SeedDataLoaderTest {

    @Autowired
    private IngredientRepository ingredientRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private TagRepository tagRepository;

    @Autowired
    private IngredientPriceRepository ingredientPriceRepository;

    @Autowired
    private EntityManager em;

    @Test
    @DisplayName("시드가 적재되고, 레시피 재료는 마스터 재료와 그 재료의 단위(기준 단위 또는 환산 단위)를 쓴다")
    void loadsSeedReferencingValidIngredients() throws Exception {
        loader().run(null);
        em.flush();
        em.clear();

        assertThat(ingredientRepository.count()).isGreaterThanOrEqualTo(150);
        List<Recipe> recipes = recipeRepository.findAll();
        assertThat(recipes).hasSizeGreaterThanOrEqualTo(300);
        assertThat(recipes).allSatisfy(recipe -> {
            assertThat(recipe.getSource()).isEqualTo(RecipeSource.AI_GENERATED);
            assertThat(recipe.getIngredients()).isNotEmpty();
            assertThat(recipe.getSteps()).isNotEmpty();
            assertThat(recipe.getTags()).isNotEmpty();
            for (RecipeIngredient ri : recipe.getIngredients()) {
                Ingredient ingredient = ri.getIngredient();
                if (ri.getUnit() != null) {
                    assertThat(ri.getUnit().equals(ingredient.getBaseUnit())
                            || ingredient.getUnitConversions().containsKey(ri.getUnit()))
                            .as("%s: %s 단위 %s", recipe.getTitle(), ingredient.getName(), ri.getUnit())
                            .isTrue();
                }
            }
        });

        assertThat(recipes).filteredOn(recipe -> recipe.getTitle().equals("돼지고기 김치찌개"))
                .extracting(Recipe::getMainImageUrl)
                .containsExactly("http://storage.test/bucket/seed/recipes/001.jpg");

        List<IngredientPrice> prices = ingredientPriceRepository.findAll();
        assertThat(prices).hasSizeGreaterThanOrEqualTo(150);
        assertThat(prices).allSatisfy(p -> {
            assertThat(p.getPricePerBaseUnit()).isPositive();
            assertThat(p.getSource()).isEqualTo(PriceSource.MANUAL);
            assertThat(p.getReferencedAt()).isNotNull();
        });
    }

    @Test
    @DisplayName("다시 실행하면 중복 적재 없이 누락된 시드 썸네일을 채운다")
    void secondRunDoesNotDuplicate() throws Exception {
        loader().run(null);
        long ingredients = ingredientRepository.count();
        long recipes = recipeRepository.count();
        long prices = ingredientPriceRepository.count();

        em.flush();
        em.createQuery("update Recipe r set r.mainImageUrl = null where r.title = :title")
                .setParameter("title", "돼지고기 김치찌개")
                .executeUpdate();
        em.clear();

        loader().run(null);
        em.clear();

        assertThat(recipeRepository.findAll())
                .filteredOn(recipe -> recipe.getTitle().equals("돼지고기 김치찌개"))
                .extracting(Recipe::getMainImageUrl)
                .containsExactly("http://storage.test/bucket/seed/recipes/001.jpg");
        assertThat(ingredientRepository.count()).isEqualTo(ingredients);
        assertThat(recipeRepository.count()).isEqualTo(recipes);
        assertThat(ingredientPriceRepository.count()).isEqualTo(prices);
    }

    private SeedDataLoader loader() {
        return new SeedDataLoader(ingredientRepository, recipeRepository, tagRepository, ingredientPriceRepository,
                new StorageProperties(null, null, null, null, null, "http://storage.test/bucket", null, null));
    }
}
