package com.whattocook.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.whattocook.ai.client.AiRecipeClient;
import com.whattocook.ai.client.AiRecipeDraft;
import com.whattocook.ai.service.IngredientSetHash;
import com.whattocook.global.security.JwtTokenProvider;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.support.TestcontainersConfiguration;
import com.whattocook.user.domain.User;
import com.whattocook.user.repository.UserRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AiRecommendationIntegrationTest {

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
    private StringRedisTemplate redisTemplate;
    /** 실제 OpenAI를 부르지 않는다. */
    @MockitoBean
    private AiRecipeClient aiRecipeClient;

    private User user;
    private User other;
    private Ingredient egg;
    private Ingredient onion;

    @BeforeEach
    void setUp() {
        user = userRepository.save(new User("ai-it@example.com", "hashed", "에이아이"));
        other = userRepository.save(new User("ai-other@example.com", "hashed", "다른사람"));
        egg = ingredientRepository.save(Ingredient.builder()
                .name("달걀").category(IngredientCategory.ETC).baseUnit("개").aliases(List.of("계란")).build());
        onion = ingredientRepository.save(Ingredient.builder()
                .name("양파").category(IngredientCategory.ETC).baseUnit("g").build());
    }

    @AfterEach
    void tearDown() {
        // 다른 통합 테스트와 같은 DB를 쓰므로 만든 데이터만 FK 순서대로 지운다.
        recipeRepository.deleteAll(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(
                IngredientSetHash.of(List.of(egg.getId(), onion.getId())), RecipeSource.AI_GENERATED, RecipeStatus.PUBLISHED));
        userRepository.deleteAll(List.of(user, other));
        ingredientRepository.deleteAll(List.of(egg, onion));
    }

    @Test
    @DisplayName("처음엔 생성 작업을 폴링해 마스터 태그가 붙은 결과를 받고, 같은 재료 집합으로 다시 요청하면 LLM 없이 재사용한다")
    void generateThenReuse() throws Exception {
        given(aiRecipeClient.generate(anyList())).willReturn(List.of(new AiRecipeDraft("달걀양파볶음", Difficulty.EASY, 10, 1,
                List.of(new AiRecipeDraft.Item("달걀", new BigDecimal("2"), "개"),
                        new AiRecipeDraft.Item("양파", new BigDecimal("100"), "g")),
                List.of("양파를 썬다", "달걀과 볶는다"), List.of("한식", "마스터에없는태그"))));

        String body = mockMvc.perform(request(user, "{\"ingredients\":[\"계란\",\"양파\"]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        String jobId = JsonPath.read(body, "$.jobId");

        String status = "PENDING";
        for (int i = 0; i < 50 && status.equals("PENDING"); i++) {
            Thread.sleep(100);
            status = JsonPath.read(mockMvc.perform(poll(user, jobId)).andReturn().getResponse().getContentAsString(),
                    "$.status");
        }
        assertThat(status).isEqualTo("COMPLETED");
        mockMvc.perform(poll(user, jobId))
                .andExpect(jsonPath("$.recipes.length()").value(1))
                .andExpect(jsonPath("$.recipes[0].title").value("달걀양파볶음"))
                .andExpect(jsonPath("$.recipes[0].source").value("AI_GENERATED"))
                .andExpect(jsonPath("$.recipes[0].ingredients[0].name").value("달걀"))
                .andExpect(jsonPath("$.recipes[0].tags.length()").value(1))
                .andExpect(jsonPath("$.recipes[0].tags[0].name").value("한식"));
        mockMvc.perform(poll(other, jobId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AI002"));

        // 입력 순서·별칭이 달라도 같은 재료 집합이면 재사용한다.
        mockMvc.perform(request(user, "{\"ingredients\":[\"양파\",\"달걀\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.recipes[0].title").value("달걀양파볶음"));
        verify(aiRecipeClient, times(1)).generate(anyList());
    }

    @Test
    @DisplayName("같은 재료 집합을 여러 사용자가 동시에 요청하면 LLM은 한 번만 부르고 모두 같은 작업으로 결과를 받는다")
    void concurrentSameIngredientSetCallsLlmOnce() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        given(aiRecipeClient.generate(anyList())).willAnswer(inv -> {
            // 모든 요청이 접수될 때까지 생성을 끝내지 않아, 진행 중 작업에 붙는 경로를 확실히 탄다.
            release.await(10, TimeUnit.SECONDS);
            return List.of(new AiRecipeDraft("달걀양파볶음", Difficulty.EASY, 10, 1,
                    List.of(new AiRecipeDraft.Item("달걀", new BigDecimal("2"), "개"),
                            new AiRecipeDraft.Item("양파", new BigDecimal("100"), "g")),
                    List.of("양파를 썬다", "달걀과 볶는다")));
        });

        int requests = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(requests);
        List<Future<String>> jobIds = new ArrayList<>();
        try {
            for (int i = 0; i < requests; i++) {
                User requester = i % 2 == 0 ? user : other;
                jobIds.add(pool.submit(() -> {
                    start.await();
                    String body = mockMvc.perform(request(requester, "{\"ingredients\":[\"계란\",\"양파\"]}"))
                            .andExpect(status().isAccepted())
                            .andReturn().getResponse().getContentAsString();
                    return JsonPath.read(body, "$.jobId");
                }));
            }
            start.countDown();
            Set<String> distinct = new HashSet<>();
            for (Future<String> jobId : jobIds) {
                distinct.add(jobId.get(10, TimeUnit.SECONDS));
            }
            assertThat(distinct).hasSize(1);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        String jobId = jobIds.get(0).get();
        for (User requester : List.of(user, other)) {
            String status = "PENDING";
            for (int i = 0; i < 50 && status.equals("PENDING"); i++) {
                Thread.sleep(100);
                status = JsonPath.read(mockMvc.perform(poll(requester, jobId)).andReturn().getResponse()
                        .getContentAsString(), "$.status");
            }
            assertThat(status).isEqualTo("COMPLETED");
        }
        verify(aiRecipeClient, times(1)).generate(anyList());
    }

    @Test
    @DisplayName("생성 한도를 넘으면 429(AI006)와 함께 한도 창이 끝날 때까지의 Retry-After(초)를 준다")
    void rateLimitedHasRetryAfter() throws Exception {
        String key = "ai:rate-limit:" + user.getId();
        redisTemplate.opsForValue().set(key, "10", Duration.ofSeconds(60));
        try {
            String retryAfter = mockMvc.perform(request(user, "{\"ingredients\":[\"계란\",\"양파\"]}"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("AI006"))
                    .andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER);
            assertThat(Long.parseLong(retryAfter)).isBetween(1L, 60L);
            verify(aiRecipeClient, never()).generate(anyList());
        } finally {
            redisTemplate.delete(key);
        }
    }

    @Test
    @DisplayName("로그인이 필요하고, 재료가 없거나 매칭되지 않으면 거부한다")
    void validation() throws Exception {
        mockMvc.perform(post("/api/recommendations/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ingredients\":[\"양파\"]}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(request(user, "{\"ingredients\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("C001"));
        mockMvc.perform(request(user, "{\"ingredients\":[\"없는재료\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AI001"));
        mockMvc.perform(poll(user, "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    private MockHttpServletRequestBuilder request(User requester, String body) {
        return post("/api/recommendations/ai")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(requester.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder poll(User requester, String jobId) {
        return get("/api/recommendations/ai/" + jobId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(requester.getId()));
    }
}
