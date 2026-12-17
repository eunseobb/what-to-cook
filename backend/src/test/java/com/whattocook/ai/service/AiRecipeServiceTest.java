package com.whattocook.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.whattocook.ai.client.AiRecipeClient;
import com.whattocook.ai.client.AiRecipeDraft;
import com.whattocook.ai.dto.AiRecipeJobStatus;
import com.whattocook.ai.dto.AiRecommendationResponse;
import com.whattocook.ai.service.AiRecipeJobStore.Job;
import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.global.error.RetryAfterException;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.service.IngredientNormalizationResult;
import com.whattocook.ingredient.service.IngredientNormalizationService;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeIngredient;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.user.demo.DemoSessionService;
import com.whattocook.user.domain.ExclusionType;
import com.whattocook.user.domain.User;
import com.whattocook.user.domain.UserExcludedIngredient;
import com.whattocook.user.repository.UserExcludedIngredientRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.DisplayName;
import org.springframework.dao.QueryTimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AiRecipeServiceTest {

    @Mock
    private IngredientNormalizationService normalizationService;
    @Mock
    private RecipeRepository recipeRepository;
    @Mock
    private UserExcludedIngredientRepository excludedIngredientRepository;
    @Mock
    private AiRecipeClient aiRecipeClient;
    @Mock
    private AiRecipeDraftValidator draftValidator;
    @Mock
    private AiRecipeJobStore jobStore;
    @Mock
    private AiRateLimiter rateLimiter;

    private static final AiRecipeProperties PROPERTIES = new AiRecipeProperties(1, 0, Duration.ofSeconds(20),
            Duration.ofMinutes(10), Duration.ofMinutes(3), new AiRecipeProperties.RateLimit(10, Duration.ofHours(1)));

    /** 제출된 작업을 바로 실행하지 않고 모아 두었다가 테스트에서 실행한다. */
    private final List<Runnable> submitted = new ArrayList<>();
    @Mock
    private ObjectProvider<DemoSessionService> demoSessions;

    private AiRecipeService service;

    private final User user = withId(new User("me@example.com", "hashed", "나"), 1L);
    private final Ingredient egg = withId(ingredient("달걀"), 10L);
    private final Ingredient peanut = withId(ingredient("땅콩"), 11L);
    private final UUID jobId = UUID.randomUUID();
    private final String hash = IngredientSetHash.of(List.of(10L));

    @BeforeEach
    void setUp() {
        service = new AiRecipeService(normalizationService, recipeRepository, excludedIngredientRepository,
                aiRecipeClient, draftValidator, jobStore, rateLimiter, PROPERTIES, submitted::add, demoSessions);
    }

    private void givenOwnedEgg() {
        given(normalizationService.normalize(List.of("계란")))
                .willReturn(new IngredientNormalizationResult(List.of(egg), List.of()));
    }

    @Test
    @DisplayName("같은 재료 집합의 AI 레시피가 있으면 LLM을 부르지 않고 재사용하며, 알레르기 재료 레시피는 뺀다")
    void cacheHit() {
        givenOwnedEgg();
        Recipe reused = aiRecipe(100L, egg);
        Recipe allergic = aiRecipe(101L, egg, peanut);
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(
                hash, RecipeSource.AI_GENERATED, RecipeStatus.PUBLISHED)).willReturn(List.of(allergic, reused));
        given(jobStore.create(any())).willReturn(jobId);
        given(excludedIngredientRepository.findAllByUserIdOrderByIngredientIdAsc(1L))
                .willReturn(List.of(new UserExcludedIngredient(user, peanut, ExclusionType.ALLERGY)));

        AiRecommendationResponse response = service.request(1L, List.of("계란"));

        assertThat(response.status()).isEqualTo(AiRecipeJobStatus.COMPLETED);
        assertThat(response.recipes()).extracting(r -> r.id()).containsExactly(100L);
        assertThat(response.recipes().get(0).source()).isEqualTo(RecipeSource.AI_GENERATED);
        verify(jobStore).create(new Job(1L, AiRecipeJobStatus.COMPLETED, List.of(101L, 100L)));
        assertThat(submitted).isEmpty();
        verify(rateLimiter, never()).tryAcquire(any());
    }

    @Test
    @DisplayName("캐시 미스면 PENDING으로 응답하고, 전용 스레드 풀에서 생성·검증·저장 후 COMPLETED로 바꾼다")
    void cacheMiss() {
        givenOwnedEgg();
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of());
        given(rateLimiter.tryAcquire(1L)).willReturn(true);
        given(jobStore.create(new Job(1L, AiRecipeJobStatus.PENDING, List.of()))).willReturn(jobId);
        given(jobStore.claimInFlight(hash, jobId)).willReturn(jobId);

        AiRecommendationResponse response = service.request(1L, List.of("계란"));

        assertThat(response).isEqualTo(AiRecommendationResponse.pending(jobId));
        verify(aiRecipeClient, never()).generate(anyList());

        List<AiRecipeDraft> drafts = List.of(mock(AiRecipeDraft.class));
        Recipe generated = aiRecipe(null, egg);
        given(aiRecipeClient.generate(List.of("달걀"))).willReturn(drafts);
        given(draftValidator.toRecipes(drafts, List.of(10L), hash)).willReturn(List.of(generated));
        given(recipeRepository.saveAll(List.of(generated))).willAnswer(inv -> {
            ReflectionTestUtils.setField(generated, "id", 200L);
            return List.of(generated);
        });
        submitted.forEach(Runnable::run);

        verify(jobStore).save(jobId, new Job(1L, AiRecipeJobStatus.COMPLETED, List.of(200L)));
        verify(jobStore).releaseInFlight(hash, jobId);
    }

    @Test
    @DisplayName("같은 재료 집합을 이미 생성 중이면 LLM·한도 없이 진행 중 작업의 jobId를 주고 함께 조회하게 한다")
    void joinInFlight() {
        givenOwnedEgg();
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of());
        UUID leader = UUID.randomUUID();
        given(jobStore.create(any())).willReturn(jobId);
        given(jobStore.claimInFlight(hash, jobId)).willReturn(leader);

        assertThat(service.request(2L, List.of("계란"))).isEqualTo(AiRecommendationResponse.pending(leader));
        verify(jobStore).delete(jobId);
        verify(jobStore).addViewer(leader, 2L, null);
        verify(rateLimiter, never()).tryAcquire(any());
        assertThat(submitted).isEmpty();

        // 시작한 사용자(1L)가 아니어도 viewer면 조회할 수 있다.
        given(jobStore.find(leader)).willReturn(Optional.of(new Job(1L, AiRecipeJobStatus.PENDING, List.of())));
        given(jobStore.isViewer(leader, 2L, null)).willReturn(true);
        assertThat(service.getJob(2L, leader)).isEqualTo(AiRecommendationResponse.pending(leader));
    }

    @Test
    @DisplayName("대기열에서 queue-timeout을 넘겨 기다린 작업은 LLM을 부르지 않고 AI004로 끝내고 한도를 되돌린다")
    void queueTimeout() {
        long enqueuedAt = System.nanoTime() - Duration.ofSeconds(21).toNanos();

        service.runQueued(enqueuedAt, jobId, 1L, List.of(egg), hash, null);

        verify(aiRecipeClient, never()).generate(anyList());
        verify(jobStore).save(jobId, Job.failed(1L, ErrorCode.AI_TIMEOUT));
        verify(rateLimiter).refund(1L);
        verify(jobStore).releaseInFlight(hash, jobId);
    }

    @Test
    @DisplayName("LLM 호출이 실패하거나 검증을 통과한 레시피가 없으면 원인 코드와 함께 작업을 FAILED로 남긴다")
    void generateFails() {
        given(aiRecipeClient.generate(List.of("달걀"))).willThrow(new BusinessException(ErrorCode.AI_UNAVAILABLE));
        service.generate(jobId, 1L, List.of(egg), hash, null);
        verify(jobStore).save(jobId, Job.failed(1L, ErrorCode.AI_UNAVAILABLE));

        willThrow(new IllegalStateException("boom")).given(aiRecipeClient).generate(List.of("달걀"));
        service.generate(jobId, 1L, List.of(egg), hash, null);

        willReturn(List.of()).given(aiRecipeClient).generate(List.of("달걀"));
        given(draftValidator.toRecipes(List.of(), List.of(10L), hash)).willReturn(List.of());
        given(recipeRepository.saveAll(List.of())).willReturn(List.of());
        service.generate(jobId, 1L, List.of(egg), hash, null);
        verify(jobStore, times(2)).save(jobId, Job.failed(1L, ErrorCode.AI_GENERATION_FAILED));
    }

    @Test
    @DisplayName("스레드 풀이 가득 차면 작업을 FAILED로 남기고 429로 거절한다")
    void rejected() {
        service = new AiRecipeService(normalizationService, recipeRepository, excludedIngredientRepository,
                aiRecipeClient, draftValidator, jobStore, rateLimiter, PROPERTIES, task -> {
            throw new RejectedExecutionException();
        }, demoSessions);
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of());
        given(rateLimiter.tryAcquire(1L)).willReturn(true);
        given(jobStore.create(any())).willReturn(jobId);
        given(jobStore.claimInFlight(hash, jobId)).willReturn(jobId);
        givenOwnedEgg();

        assertThatThrownBy(() -> service.request(1L, List.of("계란")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
        verify(jobStore).save(jobId, Job.failed(1L, ErrorCode.TOO_MANY_REQUESTS));
        verify(jobStore).releaseInFlight(hash, jobId);
        // LLM을 부르지 못했으니 한도를 되돌린다.
        verify(rateLimiter).refund(1L);
    }

    @Test
    @DisplayName("캐시 미스에서 사용자별 LLM 호출 한도를 넘으면 생성하지 않고 락을 풀고 429(AI006)로 거절한다")
    void rateLimited() {
        givenOwnedEgg();
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of());
        given(jobStore.create(any())).willReturn(jobId);
        given(jobStore.claimInFlight(hash, jobId)).willReturn(jobId);
        given(rateLimiter.tryAcquire(1L)).willReturn(false);
        given(rateLimiter.retryAfter(1L)).willReturn(Duration.ofMillis(1_500));

        assertThatThrownBy(() -> service.request(1L, List.of("계란")))
                .isInstanceOfSatisfying(RetryAfterException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_RATE_LIMITED);
                    assertThat(e.retryAfterSeconds()).isEqualTo(2);
                });
        verify(jobStore).save(jobId, Job.failed(1L, ErrorCode.TOO_MANY_REQUESTS));
        verify(jobStore).releaseInFlight(hash, jobId);
        assertThat(submitted).isEmpty();
    }

    @Test
    @DisplayName("락을 얻는 사이 앞선 작업이 저장을 끝냈으면 LLM·한도 없이 저장된 결과로 완료하고 락을 푼다")
    void reuseSavedAfterClaim() {
        givenOwnedEgg();
        Recipe saved = aiRecipe(100L, egg);
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of(), List.of(saved));
        given(jobStore.create(any())).willReturn(jobId);
        given(jobStore.claimInFlight(hash, jobId)).willReturn(jobId);
        given(excludedIngredientRepository.findAllByUserIdOrderByIngredientIdAsc(1L)).willReturn(List.of());

        AiRecommendationResponse response = service.request(1L, List.of("계란"));

        assertThat(response.status()).isEqualTo(AiRecipeJobStatus.COMPLETED);
        assertThat(response.recipes()).extracting(r -> r.id()).containsExactly(100L);
        verify(jobStore).save(jobId, new Job(1L, AiRecipeJobStatus.COMPLETED, List.of(100L)));
        verify(jobStore).releaseInFlight(hash, jobId);
        verify(rateLimiter, never()).tryAcquire(any());
        assertThat(submitted).isEmpty();
    }

    @Test
    @DisplayName("재조회로 완료한 뒤 요청자 알레르기 조회가 실패해도 공유 작업은 COMPLETED로 남는다")
    void completedJobSurvivesResponseFailure() {
        givenOwnedEgg();
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of(), List.of(aiRecipe(100L, egg)));
        given(jobStore.create(any())).willReturn(jobId);
        given(jobStore.claimInFlight(hash, jobId)).willReturn(jobId);
        given(excludedIngredientRepository.findAllByUserIdOrderByIngredientIdAsc(1L))
                .willThrow(new QueryTimeoutException("db down"));

        assertThatThrownBy(() -> service.request(1L, List.of("계란"))).isInstanceOf(QueryTimeoutException.class);
        verify(jobStore).save(jobId, new Job(1L, AiRecipeJobStatus.COMPLETED, List.of(100L)));
        verify(jobStore, never()).save(jobId, Job.failed(1L, ErrorCode.TOO_MANY_REQUESTS));
    }

    @Test
    @DisplayName("락을 얻은 뒤 재조회가 실패하면 작업을 FAILED로 남기고 락을 풀고 예외를 그대로 던진다")
    void recheckFailsAfterClaim() {
        givenOwnedEgg();
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of())
                .willThrow(new QueryTimeoutException("db down"));
        given(jobStore.create(any())).willReturn(jobId);
        given(jobStore.claimInFlight(hash, jobId)).willReturn(jobId);

        assertThatThrownBy(() -> service.request(1L, List.of("계란"))).isInstanceOf(QueryTimeoutException.class);
        verify(jobStore).save(jobId, Job.failed(1L, ErrorCode.TOO_MANY_REQUESTS));
        verify(jobStore).releaseInFlight(hash, jobId);
        verify(rateLimiter, never()).tryAcquire(any());
        assertThat(submitted).isEmpty();
    }

    @Test
    @DisplayName("demo 요청은 세션별 생성 락을 써서 다른 세션의 작업에 합류하지 않는다")
    void demoInFlightLockIsPerSession() {
        UUID session = UUID.randomUUID();
        String demoKey = hash + ":" + session;
        givenOwnedEgg();
        given(recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(any(), any(), any()))
                .willReturn(List.of());
        given(jobStore.create(any())).willReturn(jobId);
        given(jobStore.claimInFlight(demoKey, jobId)).willReturn(jobId);
        given(rateLimiter.tryAcquire(1L)).willReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(1L, null, List.of());
        auth.setDetails(session);
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            assertThat(service.request(1L, List.of("계란"))).isEqualTo(AiRecommendationResponse.pending(jobId));
        } finally {
            SecurityContextHolder.clearContext();
        }
        verify(jobStore, never()).claimInFlight(eq(hash), any());

        given(demoSessions.getIfAvailable()).willReturn(null);
        given(aiRecipeClient.generate(List.of("달걀"))).willThrow(new BusinessException(ErrorCode.AI_UNAVAILABLE));
        submitted.forEach(Runnable::run);
        verify(jobStore).releaseInFlight(demoKey, jobId);
    }

    @Test
    @DisplayName("재료가 하나도 매칭되지 않으면 거절한다")
    void noIngredient() {
        given(normalizationService.normalize(List.of("트러플")))
                .willReturn(new IngredientNormalizationResult(List.of(), List.of("트러플")));

        assertThatThrownBy(() -> service.request(1L, List.of("트러플")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_INGREDIENT_NOT_FOUND);
    }

    @Test
    @DisplayName("작업은 요청한 사용자만 조회하고, 완료되면 게시 중인 레시피만 준다")
    void getJob() {
        Recipe done = aiRecipe(100L, egg);
        Recipe deleted = aiRecipe(101L, egg);
        deleted.delete();
        given(jobStore.find(jobId)).willReturn(Optional.of(new Job(1L, AiRecipeJobStatus.COMPLETED, List.of(100L, 101L))));
        given(recipeRepository.findAllById(List.of(100L, 101L))).willReturn(List.of(deleted, done));
        given(excludedIngredientRepository.findAllByUserIdOrderByIngredientIdAsc(1L)).willReturn(List.of());

        assertThat(service.getJob(1L, jobId).recipes()).extracting(r -> r.id()).containsExactly(100L);
        assertThatThrownBy(() -> service.getJob(2L, jobId))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_JOB_NOT_FOUND);

        UUID pending = UUID.randomUUID();
        given(jobStore.find(eq(pending))).willReturn(Optional.of(new Job(1L, AiRecipeJobStatus.PENDING, List.of())));
        assertThat(service.getJob(1L, pending)).isEqualTo(AiRecommendationResponse.pending(pending));

        UUID failed = UUID.randomUUID();
        given(jobStore.find(eq(failed))).willReturn(Optional.of(Job.failed(1L, ErrorCode.AI_TIMEOUT)));
        assertThat(service.getJob(1L, failed)).satisfies(r -> {
            assertThat(r.status()).isEqualTo(AiRecipeJobStatus.FAILED);
            assertThat(r.errorCode()).isEqualTo("AI004");
            assertThat(r.recipes()).isNull();
        });
    }

    @Test
    @DisplayName("DB 장애로 세션 확인 저장이 실패해도 demo 작업을 레시피 없이 FAILED로 남긴다")
    void demoFailureIsRecordedWhenSessionCheckFails() {
        UUID session = UUID.randomUUID();
        DemoSessionService sessions = mock(DemoSessionService.class);
        given(demoSessions.getIfAvailable()).willReturn(sessions);
        willThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"))
                .given(sessions).withActiveSession(eq(1L), eq(session), eq(false), any());
        given(aiRecipeClient.generate(List.of("달걀"))).willThrow(new BusinessException(ErrorCode.AI_UNAVAILABLE));

        service.generate(jobId, 1L, List.of(egg), hash, session);
        verify(jobStore).save(jobId, Job.failed(1L, ErrorCode.AI_UNAVAILABLE, session));

        // 생성은 됐지만 저장 단계에서 DB가 죽은 경우도 같은 결과여야 한다.
        willReturn(List.of()).given(aiRecipeClient).generate(List.of("달걀"));
        given(draftValidator.toRecipes(List.of(), List.of(10L), hash)).willReturn(List.of());
        service.generate(jobId, 1L, List.of(egg), hash, session);
        verify(jobStore).save(jobId, Job.failed(1L, ErrorCode.AI_GENERATION_FAILED, session));
        verify(recipeRepository, never()).saveAll(anyList());
    }

    @Test
    void nextDemoSessionCannotReadPriorSessionsJobEvenForTheSameAccount() {
        UUID prior = UUID.randomUUID();
        given(jobStore.find(jobId)).willReturn(Optional.of(
                new Job(1L, AiRecipeJobStatus.PENDING, List.of(), null, prior)));
        var auth = new UsernamePasswordAuthenticationToken(1L, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            auth.setDetails(prior);
            assertThat(service.getJob(1L, jobId)).isEqualTo(AiRecommendationResponse.pending(jobId));
            auth.setDetails(UUID.randomUUID());
            assertThatThrownBy(() -> service.getJob(1L, jobId))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_JOB_NOT_FOUND);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static Ingredient ingredient(String name) {
        return Ingredient.builder().name(name).category(IngredientCategory.ETC).baseUnit("g").build();
    }

    private static Recipe aiRecipe(Long id, Ingredient... ingredients) {
        Recipe recipe = Recipe.builder().source(RecipeSource.AI_GENERATED).title("AI 레시피")
                .difficulty(Difficulty.EASY).cookTimeMinutes(10).servings(1)
                .ingredients(List.of(ingredients).stream().map(i -> new RecipeIngredient(i, null, null)).toList())
                .build();
        return id == null ? recipe : withId(recipe, id);
    }

    private static <T> T withId(T entity, Long id) {
        ReflectionTestUtils.setField(entity, "id", id);
        return entity;
    }
}
