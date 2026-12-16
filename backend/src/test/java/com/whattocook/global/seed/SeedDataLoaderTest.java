package com.whattocook.global.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.whattocook.global.config.JpaConfig;
import com.whattocook.global.config.StorageProperties;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.price.repository.IngredientPriceSearchMappingRepository;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recipe.repository.TagRepository;
import com.whattocook.support.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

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
    private IngredientPriceSearchMappingRepository priceSearchMappingRepository;

    @Autowired
    private EntityManager em;

    @Test
    @DisplayName("시드가 적재되고, 레시피 재료는 마스터 재료와 그 재료의 단위(기준 단위 또는 환산 단위)를 쓴다")
    void loadsSeedReferencingValidIngredients() throws Exception {
        loader(KIMCHI_STEW_KEY).run(null);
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

        assertThat(priceSearchMappingRepository.findAllEnabledWithIngredient()).isNotEmpty();
    }

    @Test
    @DisplayName("다시 실행하면 중복 적재 없이 누락된 시드 썸네일을 채운다")
    void secondRunDoesNotDuplicate() throws Exception {
        loader(KIMCHI_STEW_KEY).run(null);
        long ingredients = ingredientRepository.count();
        long recipes = recipeRepository.count();
        long prices = ingredientPriceRepository.count();

        em.flush();
        em.createQuery("update Recipe r set r.mainImageUrl = null where r.title = :title")
                .setParameter("title", "돼지고기 김치찌개")
                .executeUpdate();
        em.clear();

        loader(KIMCHI_STEW_KEY).run(null);
        em.clear();

        assertThat(recipeRepository.findAll())
                .filteredOn(recipe -> recipe.getTitle().equals("돼지고기 김치찌개"))
                .extracting(Recipe::getMainImageUrl)
                .containsExactly("http://storage.test/bucket/seed/recipes/001.jpg");
        assertThat(ingredientRepository.count()).isEqualTo(ingredients);
        assertThat(recipeRepository.count()).isEqualTo(recipes);
        assertThat(ingredientPriceRepository.count()).isEqualTo(prices);
    }

    @Test
    @DisplayName("버킷에 없는 시드 썸네일은 URL을 저장하지 않고, 업로드 후 재기동하면 연결한다")
    void skipsThumbnailMissingFromBucket() throws Exception {
        loader().run(null);
        em.flush();
        em.clear();
        assertThat(recipeRepository.findAll()).extracting(Recipe::getMainImageUrl).containsOnlyNulls();

        loader(KIMCHI_STEW_KEY).run(null);
        em.clear();
        assertThat(recipeRepository.findAll())
                .filteredOn(recipe -> recipe.getTitle().equals("돼지고기 김치찌개"))
                .extracting(Recipe::getMainImageUrl)
                .containsExactly("http://storage.test/bucket/seed/recipes/001.jpg");
    }

    @Test
    @DisplayName("스토리지에 연결하지 못해도 썸네일 없이 시드를 적재한다")
    void loadsWithoutThumbnailsWhenStorageIsDown() throws Exception {
        S3Client s3 = mock(S3Client.class);
        given(s3.listObjectsV2(any(ListObjectsV2Request.class))).willThrow(SdkClientException.create("refused"));
        loader(s3).run(null);
        em.flush();
        em.clear();

        assertThat(recipeRepository.findAll()).isNotEmpty()
                .extracting(Recipe::getMainImageUrl).containsOnlyNulls();
    }

    @Test
    @DisplayName("저장된 시드 썸네일의 객체가 버킷에 없으면 재기동 때 URL을 지우고, 목록을 못 읽으면 그대로 둔다")
    void clearsSeedThumbnailMissingFromBucket() throws Exception {
        loader(KIMCHI_STEW_KEY).run(null);
        em.flush();
        em.clear();

        S3Client down = mock(S3Client.class);
        given(down.listObjectsV2(any(ListObjectsV2Request.class))).willThrow(SdkClientException.create("refused"));
        loader(down).run(null);
        em.clear();
        assertThat(kimchiStewImageUrl()).isEqualTo("http://storage.test/bucket/seed/recipes/001.jpg");

        loader().run(null);
        em.clear();
        assertThat(kimchiStewImageUrl()).isNull();
    }

    @Test
    @DisplayName("사용자가 바꾼 이미지(시드 경로가 아닌 URL)는 객체가 없어도 지우지 않는다")
    void keepsUserImageWhenSeedObjectIsMissing() throws Exception {
        loader(KIMCHI_STEW_KEY).run(null);
        em.flush();
        em.createQuery("update Recipe r set r.mainImageUrl = 'http://storage.test/bucket/recipes/mine.jpg'"
                        + " where r.title = :title")
                .setParameter("title", "돼지고기 김치찌개")
                .executeUpdate();
        em.clear();

        loader().run(null);
        em.clear();
        assertThat(kimchiStewImageUrl()).isEqualTo("http://storage.test/bucket/recipes/mine.jpg");
    }

    private String kimchiStewImageUrl() {
        return recipeRepository.findAll().stream()
                .filter(recipe -> recipe.getTitle().equals("돼지고기 김치찌개"))
                .findFirst().orElseThrow()
                .getMainImageUrl();
    }

    private static final String KIMCHI_STEW_KEY = "seed/recipes/001.jpg";

    /** 버킷의 seed/ 아래에 uploadedKeys만 있다고 가정한다. */
    private SeedDataLoader loader(String... uploadedKeys) {
        S3Client s3 = mock(S3Client.class);
        given(s3.listObjectsV2(any(ListObjectsV2Request.class))).willReturn(ListObjectsV2Response.builder()
                .contents(Arrays.stream(uploadedKeys).map(key -> S3Object.builder().key(key).build()).toList())
                .build());
        return loader(s3);
    }

    private SeedDataLoader loader(S3Client s3) {
        return new SeedDataLoader(ingredientRepository, recipeRepository, tagRepository, ingredientPriceRepository,
                priceSearchMappingRepository,
                new StorageProperties(null, null, "bucket", null, null, "http://storage.test/bucket", null, null), s3);
    }
}
