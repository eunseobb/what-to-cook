package com.whattocook.recommendation.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.whattocook.global.config.JpaConfig;
import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Recipe;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.domain.Tag;
import com.whattocook.recipe.domain.TagType;
import com.whattocook.recipe.repository.RecipeRepository;
import com.whattocook.recipe.repository.TagRepository;
import com.whattocook.recommendation.repository.TasteWeightRepository.TagWeight;
import com.whattocook.support.TestcontainersConfiguration;
import com.whattocook.user.domain.User;
import com.whattocook.user.domain.UserPreferenceTag;
import com.whattocook.user.repository.UserPreferenceTagRepository;
import com.whattocook.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.util.Comparator;
import java.util.List;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

// localtimestamp는 트랜잭션 시작 시각으로 고정돼, 한 테스트 안에서는 경과 시간이 updated_at을 옮긴 만큼만 생긴다.
@Testcontainers(disabledWithoutDocker = true)
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.class, JpaConfig.class})
class TasteWeightRepositoryTest {

    private static final double HALF_LIFE = 30 * 24 * 3600;

    @Autowired
    private TasteWeightRepository repository;
    @Autowired
    private RecipeRepository recipeRepository;
    @Autowired
    private TagRepository tagRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private UserPreferenceTagRepository preferenceTagRepository;
    @Autowired
    private EntityManager em;

    private User user;
    private Tag korean;
    private Tag spicy;
    private Recipe recipe;

    @BeforeEach
    void setUp() {
        user = userRepository.save(new User("behavior@example.com", "hashed", "행동"));
        korean = tagRepository.save(new Tag(TagType.CUISINE, "테스트한식"));
        spicy = tagRepository.save(new Tag(TagType.TASTE, "테스트매운맛"));
        recipe = recipeRepository.save(Recipe.builder()
                .author(user).source(RecipeSource.COMMUNITY).title("매운 한식")
                .difficulty(Difficulty.EASY).cookTimeMinutes(10).servings(1).tags(List.of(korean, spicy))
                .build());
        em.flush();
    }

    @Test
    @DisplayName("레시피의 모든 태그에 더하고, 같은 태그는 누적한다")
    void addWeight() {
        repository.addWeight(user.getId(), recipe.getId(), 3, HALF_LIFE);
        repository.addWeight(user.getId(), recipe.getId(), 0.5, HALF_LIFE);

        assertThat(weights()).containsExactly(tuple(korean.getId(), 3.5), tuple(spicy.getId(), 3.5));
    }

    @Test
    @DisplayName("반감기가 지나면 행동 가중치가 절반이 되고, 온보딩 가중치는 감쇠 없이 더한다")
    void decay() {
        preferenceTagRepository.save(new UserPreferenceTag(user, korean, UserPreferenceTag.ONBOARDING_WEIGHT));
        repository.addWeight(user.getId(), recipe.getId(), 3, HALF_LIFE);
        ageBehaviorWeights("30 days");

        assertThat(weights()).containsExactly(tuple(korean.getId(), 2.5), tuple(spicy.getId(), 1.5));
    }

    @Test
    @DisplayName("더할 때 기존 값을 먼저 감쇠시킨다")
    void decayBeforeAdd() {
        repository.addWeight(user.getId(), recipe.getId(), 3, HALF_LIFE);
        ageBehaviorWeights("30 days");

        repository.addWeight(user.getId(), recipe.getId(), 2, HALF_LIFE);

        assertThat(weights()).containsExactly(tuple(korean.getId(), 3.5), tuple(spicy.getId(), 3.5));
    }

    private void ageBehaviorWeights(String interval) {
        em.flush();
        em.createNativeQuery("update user_behavior_tag_weight set updated_at = localtimestamp - cast(:interval as interval)")
                .setParameter("interval", interval).executeUpdate();
    }

    private List<Tuple> weights() {
        em.flush();
        return repository.findTasteWeights(user.getId(), HALF_LIFE).stream()
                .sorted(Comparator.comparing(TagWeight::getTagId))
                .map(w -> tuple(w.getTagId(), Math.round(w.getWeight() * 1e6) / 1e6))
                .toList();
    }
}
