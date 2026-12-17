package com.whattocook.ai.service;

import com.whattocook.ai.client.AiRecipeClient;
import com.whattocook.ai.client.AiRecipeDraft;
import com.whattocook.ai.dto.AiRecipeJobStatus;
import com.whattocook.ai.dto.AiRecommendationResponse;
import com.whattocook.ai.service.AiRecipeJobStore.Job;
import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.global.error.RetryAfterException;
import com.whattocook.global.security.DemoSessionIdentity;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.service.IngredientNormalizationService;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.RecipeStatus;
import com.whattocook.recipe.dto.RecipeDetailResponse;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.user.demo.DemoSessionService;
import com.whattocook.user.domain.ExclusionType;
import com.whattocook.user.repository.UserExcludedIngredientRepository;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * LLM 기타 추천. 재료 집합 해시가 같은 AI 레시피가 있으면 재사용하고(캐시 히트), 없으면 전용 스레드 풀에서
 * 생성·검증·저장한다. 생성은 비동기라 요청 시 jobId를 주고, 클라이언트는 결과를 폴링한다.
 * 같은 재료 집합을 이미 생성 중이면 새로 생성하지 않고 그 작업의 jobId를 준다.
 * 알레르기 재료가 든 레시피는 응답에서 뺀다(같은 해시의 레시피를 여러 사용자가 공유하므로 조회 시점에 거른다).
 */
@Slf4j
@Service
@Transactional(readOnly = true)
public class AiRecipeService {

    /** 대기열이 찼을 때 다시 시도하라고 알려 줄 시간. 생성 한 건(보통 10~20초)이 빠지기 전에 짧게 다시 확인한다. */
    static final Duration QUEUE_FULL_RETRY_AFTER = Duration.ofSeconds(5);

    private final IngredientNormalizationService normalizationService;
    private final RecipeRepository recipeRepository;
    private final UserExcludedIngredientRepository excludedIngredientRepository;
    private final AiRecipeClient aiRecipeClient;
    private final AiRecipeDraftValidator draftValidator;
    private final AiRecipeJobStore jobStore;
    private final AiRateLimiter rateLimiter;
    private final AiRecipeProperties properties;
    private final Executor executor;
    private final ObjectProvider<DemoSessionService> demoSessions;

    public AiRecipeService(IngredientNormalizationService normalizationService, RecipeRepository recipeRepository,
                           UserExcludedIngredientRepository excludedIngredientRepository, AiRecipeClient aiRecipeClient,
                           AiRecipeDraftValidator draftValidator, AiRecipeJobStore jobStore, AiRateLimiter rateLimiter,
                           AiRecipeProperties properties, @Qualifier(AiRecipeExecutorConfig.EXECUTOR) Executor executor,
                           ObjectProvider<DemoSessionService> demoSessions) {
        this.normalizationService = normalizationService;
        this.recipeRepository = recipeRepository;
        this.excludedIngredientRepository = excludedIngredientRepository;
        this.aiRecipeClient = aiRecipeClient;
        this.draftValidator = draftValidator;
        this.jobStore = jobStore;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.executor = executor;
        this.demoSessions = demoSessions;
    }

    public AiRecommendationResponse request(Long userId, List<String> inputs) {
        UUID demoSessionId = DemoSessionIdentity.current();
        List<Ingredient> owned = normalizationService.normalize(inputs).matched();
        if (owned.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_INGREDIENT_NOT_FOUND);
        }
        String hash = IngredientSetHash.of(owned.stream().map(Ingredient::getId).toList());

        List<Recipe> reused = findReusable(hash);
        if (!reused.isEmpty()) {
            UUID jobId = jobStore.create(new Job(userId, AiRecipeJobStatus.COMPLETED,
                    reused.stream().map(Recipe::getId).toList(), null, demoSessionId));
            return completed(jobId, userId, reused);
        }

        // 작업을 먼저 만들어 두어, 락을 건 직후 함께 폴링하는 요청이 없는 작업을 보지 않게 한다.
        UUID jobId = jobStore.create(new Job(userId, AiRecipeJobStatus.PENDING, List.of(), null, demoSessionId));
        UUID inFlight = jobStore.claimInFlight(inFlightKey(hash, demoSessionId), jobId);
        if (!inFlight.equals(jobId)) {
            // 같은 재료 집합을 이미 생성 중이다. LLM을 다시 부르지 않고 한도도 세지 않은 채 그 작업을 함께 폴링한다.
            jobStore.delete(jobId);
            jobStore.addViewer(inFlight, userId, demoSessionId);
            return AiRecommendationResponse.pending(inFlight);
        }

        // 큐에 넘기기 전에 실패하면 실행될 작업이 없으니, 작업을 실패로 끝내고 락을 풀어 같은 재료 요청이 락 만료까지 묶이지 않게 한다.
        List<Recipe> savedMeanwhile;
        try {
            // 재사용 조회 뒤 락을 얻기 전에 앞선 작업이 저장을 끝내고 락을 풀었을 수 있다. 그 결과가 있으면 다시 생성하지 않는다.
            savedMeanwhile = findReusable(hash);
            if (!savedMeanwhile.isEmpty()) {
                jobStore.save(jobId, new Job(userId, AiRecipeJobStatus.COMPLETED,
                        savedMeanwhile.stream().map(Recipe::getId).toList(), null, demoSessionId));
                jobStore.releaseInFlight(inFlightKey(hash, demoSessionId), jobId);
            } else {
                // 실제로 LLM을 부르는 캐시 미스만 센다.
                if (!rateLimiter.tryAcquire(userId)) {
                    throw new RetryAfterException(ErrorCode.AI_RATE_LIMITED, rateLimiter.retryAfter(userId));
                }
                long enqueuedAt = System.nanoTime();
                try {
                    executor.execute(() -> runQueued(enqueuedAt, jobId, userId, owned, hash, demoSessionId));
                } catch (RejectedExecutionException e) {
                    rateLimiter.refund(userId);
                    throw new RetryAfterException(ErrorCode.TOO_MANY_REQUESTS, QUEUE_FULL_RETRY_AFTER);
                }
            }
        } catch (RuntimeException e) {
            try {
                abandon(jobId, userId, hash, demoSessionId);
            } catch (RuntimeException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
        // 요청자별 응답(알레르기 조회)은 공유 작업 정리 범위 밖에서 만든다. 여기서 실패해도 COMPLETED 작업을 FAILED로 덮지 않는다.
        return savedMeanwhile.isEmpty() ? AiRecommendationResponse.pending(jobId) : completed(jobId, userId, savedMeanwhile);
    }

    /**
     * 대기열에서 꺼낸 작업을 실행한다. TimeLimiter는 LLM 호출만 재므로, 대기열에서 queue-timeout을 넘겨 기다렸으면
     * LLM을 부르지 않고 타임아웃으로 끝내 전체 대기 시간을 묶는다. 끝나면 같은 해시의 생성 락을 푼다.
     */
    void runQueued(long enqueuedAt, UUID jobId, Long userId, List<Ingredient> owned, String hash, UUID demoSessionId) {
        try {
            if (System.nanoTime() - enqueuedAt > properties.queueTimeout().toNanos()) {
                log.warn("AI 생성 대기열 대기 시간 초과");
                rateLimiter.refund(userId);
                recordFailure(jobId, userId, ErrorCode.AI_TIMEOUT, demoSessionId);
                return;
            }
            generate(jobId, userId, owned, hash, demoSessionId);
        } finally {
            jobStore.releaseInFlight(inFlightKey(hash, demoSessionId), jobId);
        }
    }

    /** 생성을 시작하지 못한 작업을 끝낸다. 그새 함께 폴링하던 요청은 다시 요청하라는 실패(C007)를 본다. */
    private void abandon(UUID jobId, Long userId, String hash, UUID demoSessionId) {
        jobStore.save(jobId, Job.failed(userId, ErrorCode.TOO_MANY_REQUESTS, demoSessionId));
        jobStore.releaseInFlight(inFlightKey(hash, demoSessionId), jobId);
    }

    private List<Recipe> findReusable(String hash) {
        return recipeRepository.findAllByIngredientSetHashAndSourceAndStatusOrderByIdAsc(
                hash, RecipeSource.AI_GENERATED, RecipeStatus.PUBLISHED);
    }

    /**
     * 생성 락 키. demo 작업의 결과 기록은 시작한 세션이 살아 있을 때만 되므로(persistForSession),
     * demo 요청은 세션별로 락을 두어 다른 세션의 작업에 합류해 PENDING에 묶이지 않게 한다.
     */
    private static String inFlightKey(String hash, UUID demoSessionId) {
        return demoSessionId == null ? hash : hash + ":" + demoSessionId;
    }

    public AiRecommendationResponse getJob(Long userId, UUID jobId) {
        UUID demoSessionId = DemoSessionIdentity.current();
        Job job = jobStore.find(jobId).filter(j -> (j.userId().equals(userId)
                        && Objects.equals(j.demoSessionId(), demoSessionId))
                        || jobStore.isViewer(jobId, userId, demoSessionId))
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_JOB_NOT_FOUND));
        if (job.status() == AiRecipeJobStatus.PENDING) {
            return AiRecommendationResponse.pending(jobId);
        }
        if (job.status() == AiRecipeJobStatus.FAILED) {
            // 이전 버전이 남긴 errorCode 없는 작업은 일반 실패로 본다.
            return AiRecommendationResponse.failed(jobId,
                    job.errorCode() == null ? ErrorCode.AI_GENERATION_FAILED : job.errorCode());
        }
        return completed(jobId, userId, recipeRepository.findAllById(job.recipeIds()));
    }

    /**
     * 전용 스레드 풀에서 실행한다. 실패해도 예외를 밖으로 던지지 않고 작업을 원인 코드와 함께 FAILED로 남긴다.
     */
    void generate(UUID jobId, Long userId, List<Ingredient> owned, String hash, UUID demoSessionId) {
        try {
            List<AiRecipeDraft> drafts = aiRecipeClient.generate(owned.stream().map(Ingredient::getName).toList());
            List<Recipe> recipes = draftValidator.toRecipes(drafts, owned.stream().map(Ingredient::getId).toList(), hash);
            persistForSession(userId, demoSessionId, () -> {
                List<Long> ids = recipeRepository.saveAll(recipes).stream().map(Recipe::getId).toList();
                jobStore.save(jobId, ids.isEmpty() ? Job.failed(userId, ErrorCode.AI_GENERATION_FAILED, demoSessionId)
                        : new Job(userId, AiRecipeJobStatus.COMPLETED, ids, null, demoSessionId));
            });
        } catch (BusinessException e) {
            log.warn("AI 레시피 생성 실패: code={}", e.getErrorCode().getCode());
            recordFailure(jobId, userId, e.getErrorCode(), demoSessionId);
        } catch (RuntimeException e) {
            if (demoSessionId == null) {
                log.warn("AI 레시피 생성 실패: jobId={}", jobId, e);
            } else {
                log.warn("Demo AI 레시피 생성 실패");
            }
            recordFailure(jobId, userId, ErrorCode.AI_GENERATION_FAILED, demoSessionId);
        }
    }

    private void recordFailure(UUID jobId, Long userId, ErrorCode code, UUID demoSessionId) {
        Job failed = Job.failed(userId, code, demoSessionId);
        try {
            persistForSession(userId, demoSessionId, () -> jobStore.save(jobId, failed));
        } catch (RuntimeException e) {
            // DB 장애로 세션 확인까지 실패해도 TTL까지 PENDING으로 두지 않는다. 레시피 없는 상태값이고 getJob이 세션 ID로 거른다.
            log.warn("AI 작업 실패 기록 중 세션 확인 실패, 실패 상태만 저장");
            jobStore.save(jobId, failed);
        }
    }

    private void persistForSession(long userId, UUID demoSessionId, Runnable persist) {
        if (demoSessionId == null) {
            persist.run();
            return;
        }
        DemoSessionService sessions = demoSessions.getIfAvailable();
        if (sessions != null) {
            sessions.withActiveSession(userId, demoSessionId, false, persist);
        }
    }

    private AiRecommendationResponse completed(UUID jobId, Long userId, List<Recipe> recipes) {
        Set<Long> allergyIds = excludedIngredientRepository.findAllByUserIdOrderByIngredientIdAsc(userId).stream()
                .filter(e -> e.getType() == ExclusionType.ALLERGY)
                .map(e -> e.getIngredient().getId())
                .collect(Collectors.toSet());
        List<RecipeDetailResponse> visible = recipes.stream()
                .filter(r -> r.getStatus() == RecipeStatus.PUBLISHED)
                .filter(r -> r.getIngredients().stream().noneMatch(i -> allergyIds.contains(i.getIngredient().getId())))
                .sorted(Comparator.comparing(Recipe::getId))
                .map(RecipeDetailResponse::from)
                .toList();
        return AiRecommendationResponse.completed(jobId, visible);
    }
}
