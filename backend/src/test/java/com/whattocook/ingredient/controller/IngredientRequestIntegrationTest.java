package com.whattocook.ingredient.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.whattocook.global.security.JwtTokenProvider;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.domain.IngredientRequest;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.ingredient.repository.IngredientRequestRepository;
import com.whattocook.ingredient.service.IngredientRequestRateLimiter;
import com.whattocook.support.TestcontainersConfiguration;
import com.whattocook.user.domain.User;
import com.whattocook.user.repository.UserRepository;
import java.util.List;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 재료 추가 요청: 로그인 필요, 마스터 매칭 시 미저장, 중복 미적재, 입력 검증, 사용자별 한도를 실제 DB·Redis로 확인한다. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class IngredientRequestIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtTokenProvider jwtTokenProvider;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private IngredientRequestRepository ingredientRequestRepository;
    @Autowired
    private IngredientRequestRateLimiter rateLimiter;

    private User user;
    private Ingredient ingredient;

    @BeforeEach
    void setUp() {
        user = userRepository.save(new User("ingredient-request@example.com", "hashed", "요청러"));
        ingredient = ingredientRepository.save(Ingredient.builder().name("요청테스트고수")
                .category(IngredientCategory.VEGETABLE).baseUnit("g").aliases(List.of("요청테스트향채")).build());
        rateLimiter.clear(user.getId());
    }

    @AfterEach
    void tearDown() {
        ingredientRequestRepository.deleteAll();
        ingredientRepository.delete(ingredient);
        userRepository.delete(user);
        rateLimiter.clear(user.getId());
    }

    @Test
    @DisplayName("로그인이 필요하고, 마스터·별칭에 있으면 저장 없이 해당 재료를 준다")
    void existingIngredient() throws Exception {
        mockMvc.perform(post("/api/ingredients/requests").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"미나리싹\"}"))
                .andExpect(status().isUnauthorized());

        request("요청테스트 향채")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXISTING"))
                .andExpect(jsonPath("$.ingredient.id").value(ingredient.getId()))
                .andExpect(jsonPath("$.ingredient.name").value("요청테스트고수"));
        assertThat(ingredientRequestRepository.count()).isZero();
    }

    @Test
    @DisplayName("같은 이름(정규화 기준)을 다시 요청해도 한 번만 쌓인다")
    void deduplicate() throws Exception {
        request("  미나리싹 ").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REQUESTED"));
        request("미나리 싹").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REQUESTED"));

        List<IngredientRequest> saved = ingredientRequestRepository.findAll();
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getName()).isEqualTo("미나리싹");
        assertThat(saved.get(0).getNormalizedName()).isEqualTo("미나리싹");
    }

    @Test
    @DisplayName("빈 이름과 30자 초과 이름은 400으로 거절한다")
    void validateName() throws Exception {
        request("   ").andExpect(status().isBadRequest());
        request("가".repeat(31)).andExpect(status().isBadRequest());
        assertThat(ingredientRequestRepository.count()).isZero();
    }

    @Test
    @DisplayName("사용자별 하루 20건을 넘으면 429(I001)로 거절한다")
    void rateLimit() throws Exception {
        for (int i = 0; i < 20; i++) {
            request("없는재료" + i).andExpect(status().isOk());
        }
        request("없는재료20")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("I001"));
        assertThat(ingredientRequestRepository.count()).isEqualTo(20);
    }

    private ResultActions request(String name) throws Exception {
        return mockMvc.perform(post("/api/ingredients/requests")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenProvider.createAccessToken(user.getId()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\"}"));
    }
}
