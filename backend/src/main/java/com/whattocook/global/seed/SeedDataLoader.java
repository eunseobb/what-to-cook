package com.whattocook.global.seed;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.whattocook.global.config.StorageProperties;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.IngredientPriceSearchMapping;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.price.repository.IngredientPriceSearchMappingRepository;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.RecipeStep;
import com.whattocook.recipe.domain.Tag;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recipe.repository.TagRepository;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * 콜드 스타트용 시드 데이터(재료 마스터, AI 생성 레시피, 재료 가격)를 local 및 demo 프로파일에서 적재한다.
 * 테이블별로 비어 있을 때 적재하고, 기존 시드 레시피에는 새 썸네일을 연결한다.
 * 썸네일은 버킷에 객체가 있을 때만 연결한다(새 환경은 버킷이 비어 있어 404가 난다).
 * 자동완성 색인은 ApplicationReadyEvent에서 다시 만들어지므로 여기서 적재한 재료도 반영된다.
 */
@Slf4j
@Component
@Profile({"local", "demo"})
@RequiredArgsConstructor
public class SeedDataLoader implements ApplicationRunner {

    static final String INGREDIENTS = "seed/ingredients.csv";
    static final String RECIPES = "seed/recipes.json";
    static final String PRICES = "seed/ingredient-prices.csv";
    static final String PRICE_SEARCH_MAPPINGS = "seed/ingredient-price-search-mappings.csv";
    static final String SEED_IMAGE_PREFIX = "seed/";

    private final IngredientRepository ingredientRepository;
    private final RecipeRepository recipeRepository;
    private final TagRepository tagRepository;
    private final IngredientPriceRepository ingredientPriceRepository;
    private final IngredientPriceSearchMappingRepository priceSearchMappingRepository;
    private final StorageProperties storageProperties;
    private final S3Client s3Client;

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        if (ingredientRepository.count() == 0) {
            List<Ingredient> ingredients = readCsv(INGREDIENTS).stream().map(SeedDataLoader::toIngredient).toList();
            ingredientRepository.saveAll(ingredients);
            log.info("seed: ingredients {}", ingredients.size());
        }
        Map<String, Ingredient> ingredientByName = ingredientRepository.findAll().stream()
                .collect(Collectors.toMap(Ingredient::getName, Function.identity()));

        List<SeedRecipe> seedRecipes = readRecipes();
        Optional<Set<String>> listedKeys = uploadedSeedImageKeys();
        if (recipeRepository.count() == 0) {
            Set<String> uploadedKeys = listedKeys.orElse(Set.of());
            Map<String, Tag> tagByName = tagRepository.findAll().stream()
                    .collect(Collectors.toMap(Tag::getName, Function.identity()));
            List<Recipe> recipes = seedRecipes.stream()
                    .map(r -> r.toRecipe(ingredientByName, tagByName, imageUrl(r, uploadedKeys))).toList();
            recipeRepository.saveAll(recipes);
            log.info("seed: recipes {}", recipes.size());
        } else if (listedKeys.isPresent()) {
            // 목록을 읽었으면 객체가 없는 시드의 URL은 지운다(#55로 빈 버킷에서 저장된 404 URL 정리).
            // 목록을 못 읽었으면 객체 유무를 모르므로 기존 URL을 그대로 둔다.
            String seedImagePrefix = storageProperties.publicBaseUrl() + "/" + SEED_IMAGE_PREFIX;
            for (SeedRecipe recipe : seedRecipes) {
                if (recipe.imageKey() != null) {
                    recipeRepository.syncSeedThumbnail(recipe.title(), imageUrl(recipe, listedKeys.get()),
                            seedImagePrefix);
                }
            }
        }

        if (ingredientPriceRepository.count() == 0) {
            List<IngredientPrice> prices = readCsv(PRICES).stream()
                    .map(row -> toPrice(row, ingredientByName)).toList();
            ingredientPriceRepository.saveAll(prices);
            log.info("seed: ingredient prices {}", prices.size());
        }

        if (priceSearchMappingRepository.count() == 0) {
            List<IngredientPriceSearchMapping> mappings = readCsv(PRICE_SEARCH_MAPPINGS).stream()
                    .map(row -> new IngredientPriceSearchMapping(find(ingredientByName, row[0], PRICE_SEARCH_MAPPINGS),
                            row[1], emptyToNull(row[2]), emptyToNull(row[3])))
                    .toList();
            priceSearchMappingRepository.saveAll(mappings);
            log.info("seed: ingredient price search mappings {}", mappings.size());
        }
    }

    /** 시드 썸네일은 S3의 imageKey에 있다(scripts/generate-recipe-thumbnails.py --upload). 올라가 있지 않으면 null */
    private String imageUrl(SeedRecipe recipe, Set<String> uploadedKeys) {
        // Set.of()는 contains(null)에서 NPE를 던지므로 imageKey가 없는 레시피를 먼저 거른다
        return recipe.imageKey() != null && uploadedKeys.contains(recipe.imageKey())
                ? storageProperties.publicBaseUrl() + "/" + recipe.imageKey() : null;
    }

    /** 레시피마다 HeadObject를 보내지 않고 접두어 목록을 한 번에 받는다. 스토리지에 연결하지 못하면 empty */
    private Optional<Set<String>> uploadedSeedImageKeys() {
        Set<String> keys = new HashSet<>();
        try {
            String token = null;
            do {
                ListObjectsV2Response page = s3Client.listObjectsV2(ListObjectsV2Request.builder()
                        .bucket(storageProperties.bucket()).prefix(SEED_IMAGE_PREFIX).continuationToken(token).build());
                page.contents().stream().map(S3Object::key).forEach(keys::add);
                token = page.nextContinuationToken();
            } while (token != null);
        } catch (SdkException e) {
            log.warn("seed: 썸네일 목록을 읽지 못해 썸네일 연결을 건너뛴다 ({})", e.getMessage());
            return Optional.empty();
        }
        return Optional.of(keys);
    }

    /** name,category,base_unit,pantry_staple,aliases(|),unit_conversions(단위:환산량|) */
    private static Ingredient toIngredient(String[] row) {
        Map<String, BigDecimal> conversions = new HashMap<>();
        for (String pair : split(row[5])) {
            String[] kv = pair.split(":");
            conversions.put(kv[0], new BigDecimal(kv[1]));
        }
        return Ingredient.builder()
                .name(row[0])
                .category(IngredientCategory.valueOf(row[1]))
                .baseUnit(row[2])
                .pantryStaple(Boolean.parseBoolean(row[3]))
                .aliases(split(row[4]))
                .unitConversions(conversions)
                .build();
    }

    /** ingredient,price,package_amount,reference_date → 기준 단위당 가격(출처 MANUAL, 기준 시각은 그날 0시) */
    private static IngredientPrice toPrice(String[] row, Map<String, Ingredient> ingredientByName) {
        BigDecimal perBaseUnit = new BigDecimal(row[1]).divide(new BigDecimal(row[2]), 4, RoundingMode.HALF_UP);
        return new IngredientPrice(find(ingredientByName, row[0], PRICES), perBaseUnit,
                LocalDate.parse(row[3]).atStartOfDay(), PriceSource.MANUAL);
    }

    private static String emptyToNull(String value) {
        return value.isBlank() ? null : value;
    }

    private static List<String> split(String value) {
        return value.isEmpty() ? List.of() : Arrays.asList(value.split("\\|"));
    }

    private static <T> T find(Map<String, T> byName, String name, String file) {
        T found = byName.get(name);
        if (found == null) {
            throw new IllegalStateException(file + ": unknown reference '" + name + "'");
        }
        return found;
    }

    /** '#' 주석 줄과 헤더 줄을 건너뛴다. 값에 쉼표가 없는 단순 CSV만 다룬다. */
    private static List<String[]> readCsv(String path) throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ClassPathResource(path).getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .skip(1)
                    .map(line -> line.split(",", -1))
                    .toList();
        }
    }

    private static List<SeedRecipe> readRecipes() throws IOException {
        try (InputStream in = new ClassPathResource(RECIPES).getInputStream()) {
            return new ObjectMapper().readValue(in, new TypeReference<>() {
            });
        }
    }

    record SeedRecipe(String title, Difficulty difficulty, int cookTimeMinutes, int servings, List<String> tags,
                      String imageKey, List<SeedIngredient> ingredients, List<String> steps) {

        Recipe toRecipe(Map<String, Ingredient> ingredientByName, Map<String, Tag> tagByName, String mainImageUrl) {
            return Recipe.builder()
                    .source(RecipeSource.AI_GENERATED)
                    .mainImageUrl(mainImageUrl)
                    .title(title)
                    .difficulty(difficulty)
                    .cookTimeMinutes(cookTimeMinutes)
                    .servings(servings)
                    .ingredients(ingredients.stream()
                            .map(i -> new RecipeIngredient(find(ingredientByName, i.name(), RECIPES),
                                    i.quantity(), i.unit()))
                            .toList())
                    .steps(steps.stream().map(s -> new RecipeStep(s, null)).toList())
                    .tags(tags.stream().map(t -> find(tagByName, t, RECIPES)).toList())
                    .build();
        }
    }

    record SeedIngredient(String name, BigDecimal quantity, String unit) {
    }
}
