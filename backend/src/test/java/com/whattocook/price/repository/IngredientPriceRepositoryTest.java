package com.whattocook.price.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.whattocook.global.config.JpaConfig;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.repository.IngredientRepository;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.IngredientPriceSearchMapping;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.support.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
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
class IngredientPriceRepositoryTest {

    private static final LocalDateTime MORNING = LocalDateTime.of(2026, 12, 16, 6, 0);

    @Autowired
    private IngredientRepository ingredientRepository;

    @Autowired
    private IngredientPriceRepository priceRepository;

    @Autowired
    private IngredientPriceSearchMappingRepository mappingRepository;

    @Autowired
    private EntityManager em;

    private Ingredient ingredient(String name) {
        return ingredientRepository.save(Ingredient.builder().name(name).category(IngredientCategory.VEGETABLE)
                .baseUnit("g").unitConversions(Map.of("개", new BigDecimal("200"))).build());
    }

    @Test
    @DisplayName("재료·출처별 가장 최근 기준 시각의 가격을 찾는다 (같은 날 06시·18시를 구분한다)")
    void findLatestBySource() {
        Ingredient onion = ingredient("양파");
        priceRepository.saveAll(List.of(
                new IngredientPrice(onion, new BigDecimal("3"), MORNING, PriceSource.NAVER_SHOPPING),
                new IngredientPrice(onion, new BigDecimal("4"), MORNING.plusHours(12), PriceSource.NAVER_SHOPPING),
                new IngredientPrice(onion, new BigDecimal("9"), MORNING.plusDays(1), PriceSource.MANUAL)));
        em.flush();
        em.clear();

        assertThat(priceRepository.findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(onion.getId(),
                PriceSource.NAVER_SHOPPING))
                .get().extracting(IngredientPrice::getPricePerBaseUnit)
                .satisfies(price -> assertThat(price).isEqualByComparingTo("4"));
    }

    @Test
    @DisplayName("카테고리 평균 후보: 같은 카테고리·기준 단위 재료마다 네이버 최신값 우선, 없으면 수동 시드 최신값 한 건")
    void findCurrentPricesInCategory() {
        Ingredient target = ingredient("양파");
        Ingredient naverAndManual = ingredient("감자");
        Ingredient manualOnly = ingredient("당근");
        Ingredient otherUnit = ingredientRepository.save(Ingredient.builder().name("달걀")
                .category(IngredientCategory.VEGETABLE).baseUnit("개").build());
        Ingredient otherCategory = ingredientRepository.save(Ingredient.builder().name("소고기")
                .category(IngredientCategory.MEAT).baseUnit("g").build());
        priceRepository.saveAll(List.of(
                new IngredientPrice(target, new BigDecimal("100"), MORNING, PriceSource.NAVER_SHOPPING),
                new IngredientPrice(naverAndManual, new BigDecimal("3"), MORNING, PriceSource.NAVER_SHOPPING),
                new IngredientPrice(naverAndManual, new BigDecimal("4"), MORNING.plusHours(12),
                        PriceSource.NAVER_SHOPPING),
                new IngredientPrice(naverAndManual, new BigDecimal("9"), MORNING.plusDays(1), PriceSource.MANUAL),
                new IngredientPrice(manualOnly, new BigDecimal("5"), MORNING.minusDays(2), PriceSource.MANUAL),
                new IngredientPrice(manualOnly, new BigDecimal("6"), MORNING.minusDays(1), PriceSource.MANUAL),
                new IngredientPrice(otherUnit, new BigDecimal("300"), MORNING, PriceSource.MANUAL),
                new IngredientPrice(otherCategory, new BigDecimal("50"), MORNING, PriceSource.MANUAL)));
        em.flush();
        em.clear();

        List<IngredientPrice> found = priceRepository.findCurrentPricesInCategory("VEGETABLE", "g", target.getId());

        assertThat(found).extracting(IngredientPrice::getPricePerBaseUnit)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactlyInAnyOrder(new BigDecimal("4"), new BigDecimal("6"));
    }

    @Test
    @DisplayName("활성 매핑만 재료·단위 환산과 함께 읽는다")
    void findAllEnabledWithIngredient() {
        Ingredient onion = ingredient("양파");
        Ingredient potato = ingredient("감자");
        mappingRepository.save(new IngredientPriceSearchMapping(onion, "양파", "채소", "즙|분말"));
        IngredientPriceSearchMapping disabled = new IngredientPriceSearchMapping(potato, "감자", null, null);
        mappingRepository.save(disabled);
        em.flush();
        em.createQuery("update IngredientPriceSearchMapping m set m.enabled = false where m.ingredientId = :id")
                .setParameter("id", potato.getId()).executeUpdate();
        em.clear();

        List<IngredientPriceSearchMapping> found = mappingRepository.findAllEnabledWithIngredient();
        em.clear();  // 지연 로딩 없이 읽혀야 한다

        assertThat(found).singleElement().satisfies(m -> {
            assertThat(m.getIngredient().getName()).isEqualTo("양파");
            assertThat(m.getIngredient().getUnitConversions()).containsKey("개");
            assertThat(m.excludeKeywordList()).containsExactly("즙", "분말");
        });
    }
}
