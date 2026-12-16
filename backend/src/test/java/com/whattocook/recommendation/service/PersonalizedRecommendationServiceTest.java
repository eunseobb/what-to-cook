package com.whattocook.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.whattocook.global.common.CursorPageResponse;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recommendation.dto.PersonalizedRecipeResponse;
import com.whattocook.recommendation.repository.PersonalizedRecommendationRepository;
import com.whattocook.recommendation.repository.PersonalizedRecommendationRepository.TasteCandidate;
import com.whattocook.user.domain.User;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PersonalizedRecommendationServiceTest {

    @Mock
    private PersonalizedRecommendationRepository personalizedRepository;
    @Mock
    private RecipeRepository recipeRepository;
    @Mock
    private RankingSnapshotStore snapshotStore;

    private PersonalizedRecommendationService service;

    private final User user = withId(new User("me@example.com", "hashed", "나"), 1L);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new PersonalizedRecommendationService(personalizedRepository, recipeRepository,
                new RecommendationProperties(0.6, 0.25, 0.15, 200, Duration.ofDays(30), Duration.ofMinutes(10)),
                snapshotStore);
        given(personalizedRepository.findTasteCandidates(1L, Duration.ofDays(30).toSeconds(), 200)).willReturn(List.of(
                new Candidate(1L, 1.5), new Candidate(3L, 0.75), new Candidate(2L, 0)));
        Map<Long, Recipe> recipes = Map.of(1L, recipe(1L, 0), 2L, recipe(2L, 9), 3L, recipe(3L, 0));
        given(recipeRepository.findAllById(any())).willAnswer(inv -> ((List<Long>) inv.getArgument(0)).stream()
                .map(recipes::get).filter(Objects::nonNull).toList());
    }

    @Test
    @DisplayName("취향·인기도 가중합으로 정렬하고 일치율 가중치는 쓰지 않는다")
    void rank() {
        CursorPageResponse<PersonalizedRecipeResponse> page = service.recommend(1L, null, 20);

        assertThat(page.items()).extracting(r -> r.recipe().id()).containsExactly(1L, 2L, 3L);
        // 취향 1 × 0.25, 인기도 1 × 0.15, 취향 0.5 × 0.25
        assertThat(page.items()).extracting(PersonalizedRecipeResponse::score)
                .containsExactly(0.25, 0.15, 0.125);
        assertThat(page.hasNext()).isFalse();
    }

    @Test
    @DisplayName("첫 페이지 순위를 스냅샷으로 저장하고, 다음 페이지는 스냅샷의 오프셋부터 준다")
    @SuppressWarnings("unchecked")
    void paginate() {
        ArgumentCaptor<List<PersonalizedRecommendationService.RankedRecipe>> saved = ArgumentCaptor.forClass(List.class);

        CursorPageResponse<PersonalizedRecipeResponse> first = service.recommend(1L, null, 2);
        verify(snapshotStore).save(eq("personalized:1"), saved.capture());
        given(snapshotStore.load("personalized:1", PersonalizedRecommendationService.RankedRecipe.class))
                .willReturn(Optional.of(saved.getValue()));
        CursorPageResponse<PersonalizedRecipeResponse> second = service.recommend(1L, first.nextCursor(), 2);

        verify(personalizedRepository, times(1)).findTasteCandidates(any(), anyDouble(), anyInt());

        assertThat(first.items()).extracting(r -> r.recipe().id()).containsExactly(1L, 2L);
        assertThat(first.nextCursor()).isEqualTo("2");
        assertThat(second.items()).extracting(r -> r.recipe().id()).containsExactly(3L);
        assertThat(second.hasNext()).isFalse();
    }

    @Test
    @DisplayName("스냅샷 페이지에서도 현재 알레르기 재료가 든 레시피는 뺀다")
    @SuppressWarnings("unchecked")
    void snapshotPageAppliesCurrentAllergy() {
        ArgumentCaptor<List<PersonalizedRecommendationService.RankedRecipe>> saved = ArgumentCaptor.forClass(List.class);
        CursorPageResponse<PersonalizedRecipeResponse> first = service.recommend(1L, null, 2);
        verify(snapshotStore).save(eq("personalized:1"), saved.capture());
        given(snapshotStore.load("personalized:1", PersonalizedRecommendationService.RankedRecipe.class))
                .willReturn(Optional.of(saved.getValue()));
        given(recipeRepository.findRecipeIdsWithAllergy(1L, List.of(3L))).willReturn(List.of(3L));

        assertThat(service.recommend(1L, first.nextCursor(), 2).items()).isEmpty();
    }

    private Recipe recipe(Long id, int likeCount) {
        Recipe recipe = withId(Recipe.builder()
                .author(user).source(RecipeSource.COMMUNITY).title("레시피" + id)
                .difficulty(Difficulty.EASY).cookTimeMinutes(10).servings(1)
                .build(), id);
        ReflectionTestUtils.setField(recipe, "likeCount", likeCount);
        return recipe;
    }

    private static <T> T withId(T entity, Long id) {
        ReflectionTestUtils.setField(entity, "id", id);
        return entity;
    }

    private record Candidate(Long getRecipeId, double getTasteScore) implements TasteCandidate {
    }
}
