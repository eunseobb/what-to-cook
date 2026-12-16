package com.whattocook.recommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.whattocook.ai.client.AiRecipeClient;
import com.whattocook.ai.service.IngredientSetHash;
import com.whattocook.global.security.JwtTokenProvider;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.Tag;
import com.whattocook.recipe.domain.TagType;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recipe.repository.TagRepository;
import com.whattocook.support.TestcontainersConfiguration;
import com.whattocook.user.domain.ExclusionType;
import com.whattocook.user.domain.User;
import com.whattocook.user.domain.UserExcludedIngredient;
import com.whattocook.user.domain.UserPreferenceTag;
import com.whattocook.user.repository.UserExcludedIngredientRepository;
import com.whattocook.user.repository.UserPreferenceTagRepository;
import com.whattocook.user.repository.UserRepository;
import java.util.Arrays;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 알레르기 하드 필터는 재료 추천·내 취향 추천(네이티브 SQL), 레시피 목록(QueryDSL), AI 추천(자바 필터) 4곳에 따로 있다.
 * 한 곳만 바뀌어도 알레르기 레시피가 노출되지 않게, 알레르기를 받는 모든 목록 API를 한 테스트에서 검사한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AllergyExclusionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtTokenProvider jwtTokenProvider;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private RecipeRepository recipeRepository;
    @Autowired
    private TagRepository tagRepository;
    @Autowired
    private UserPreferenceTagRepository preferenceTagRepository;
    @Autowired
    private UserExcludedIngredientRepository excludedIngredientRepository;
    /** 캐시 히트 경로만 검사하므로 LLM은 불리지 않는다. 다른 AI 통합 테스트와 컨텍스트를 공유하려고 같은 Mock을 둔다. */
    @MockitoBean
    private AiRecipeClient aiRecipeClient;

    private User user;
    private Ingredient safe;
    private Ingredient allergen;
    private Tag tag;
    private List<Recipe> safeRecipes;
    private List<Recipe> allergenRecipes;

    @BeforeEach
    void setUp() {
        // 사용자·재료·태그를 이 테스트 전용으로 둬서 사용자별 캐시나 다른 테스트 데이터에 영향받지 않게 한다.
        user = userRepository.save(new User("allergy-it@example.com", "hashed", "알레르기"));
        safe = ingredient("알레르기IT안전재료");
        allergen = ingredient("알레르기IT땅콩");
        tag = tagRepository.save(new Tag(TagType.CUISINE, "알레르기IT태그"));
        preferenceTagRepository.save(new UserPreferenceTag(user, tag, 1.0));
        excludedIngredientRepository.save(new UserExcludedIngredient(user, allergen, ExclusionType.ALLERGY));

        String aiHash = IngredientSetHash.of(List.of(safe.getId(), allergen.getId()));
        safeRecipes = List.of(recipe("알레르기IT 안전 레시피", RecipeSource.COMMUNITY, null, safe),
                recipe("알레르기IT 안전 AI 레시피", RecipeSource.AI_GENERATED, aiHash, safe));
        allergenRecipes = List.of(recipe("알레르기IT 땅콩 레시피", RecipeSource.COMMUNITY, null, safe, allergen),
                recipe("알레르기IT 땅콩 AI 레시피", RecipeSource.AI_GENERATED, aiHash, safe, allergen));
    }

    @AfterEach
    void tearDown() {
        // 다른 통합 테스트와 같은 DB를 쓰므로 만든 데이터만 FK 순서대로 지운다. 선호 태그·제외 재료는 사용자 CASCADE로 지워진다.
        recipeRepository.deleteAll(safeRecipes);
        recipeRepository.deleteAll(allergenRecipes);
        userRepository.deleteAll(List.of(user));
        tagRepository.deleteAll(List.of(tag));
        ingredientRepository.deleteAll(List.of(safe, allergen));
    }

    @Test
    @DisplayName("알레르기를 받는 모든 목록 API에서 알레르기 재료가 든 레시피가 빠진다")
    void excludesAllergenRecipesFromEveryList() throws Exception {
        String ingredients = "{\"ingredients\":[\"" + safe.getName() + "\",\"" + allergen.getName() + "\"]}";
        String tagId = tag.getId().toString();
        Map<String, List<Integer>> responses = Map.of(
                "재료 추천(POST)", ids(post("/api/recommendations")
                        .contentType(MediaType.APPLICATION_JSON).content(ingredients), "$.items[*].recipe.id"),
                "재료 추천(GET)", ids(get("/api/recommendations")
                        .param("ingredient", safe.getId().toString(), allergen.getId().toString()), "$.items[*].recipe.id"),
                "내 취향 추천", ids(get("/api/recommendations/personalized").param("size", "50"), "$.items[*].recipe.id"),
                "인기 목록", ids(get("/api/recipes").param("sort", "POPULAR").param("tag", tagId), "$.items[*].id"),
                "새 레시피 목록", ids(get("/api/recipes").param("tag", tagId), "$.items[*].id"),
                "AI 목록", ids(get("/api/recipes").param("source", "AI_GENERATED").param("tag", tagId), "$.items[*].id"),
                "AI 추천 캐시 히트", ids(post("/api/recommendations/ai")
                        .contentType(MediaType.APPLICATION_JSON).content(ingredients), "$.recipes[*].id"));

        Integer safeCommunity = safeRecipes.get(0).getId().intValue();
        Integer safeAi = safeRecipes.get(1).getId().intValue();
        List<Integer> allergenIds = allergenRecipes.stream().map(r -> r.getId().intValue()).toList();
        // 필터가 빠지면 노출된 API를 모두 보여 주도록 soft assertion으로 모은다.
        assertSoftly(soft -> responses.forEach((api, ids) -> soft.assertThat(ids).as(api)
                .doesNotContainAnyElementsOf(allergenIds)));
        // 빈 응답으로 통과하지 않게, 같은 조건의 안전한 레시피는 나오는지 함께 본다.
        assertThat(responses.get("재료 추천(POST)")).contains(safeCommunity);
        assertThat(responses.get("재료 추천(GET)")).contains(safeCommunity);
        assertThat(responses.get("내 취향 추천")).contains(safeCommunity);
        assertThat(responses.get("인기 목록")).contains(safeCommunity, safeAi);
        assertThat(responses.get("새 레시피 목록")).contains(safeCommunity, safeAi);
        assertThat(responses.get("AI 목록")).containsExactly(safeAi);
        assertThat(responses.get("AI 추천 캐시 히트")).containsExactly(safeAi);
    }

    private List<Integer> ids(MockHttpServletRequestBuilder request, String path) throws Exception {
        String body = mockMvc.perform(request
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(user.getId())))
                .andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, path);
    }

    private Ingredient ingredient(String name) {
        return ingredientRepository.save(Ingredient.builder()
                .name(name).category(IngredientCategory.ETC).baseUnit("g").build());
    }

    private Recipe recipe(String title, RecipeSource source, String hash, Ingredient... ingredients) {
        return recipeRepository.save(Recipe.builder()
                .author(source == RecipeSource.COMMUNITY ? user : null).source(source).ingredientSetHash(hash).title(title)
                .difficulty(Difficulty.EASY).cookTimeMinutes(10).servings(1).tags(List.of(tag))
                .ingredients(Arrays.stream(ingredients).map(i -> new RecipeIngredient(i, null, null)).toList())
                .build());
    }
}
