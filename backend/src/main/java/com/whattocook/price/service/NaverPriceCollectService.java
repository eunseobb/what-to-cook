package com.whattocook.price.service;

import com.whattocook.price.client.NaverShoppingClient;
import com.whattocook.price.client.NaverShoppingProperties;
import com.whattocook.price.domain.IngredientPrice;
import com.whattocook.price.domain.IngredientPriceSearchMapping;
import com.whattocook.price.domain.PriceSource;
import com.whattocook.price.repository.IngredientPriceRepository;
import com.whattocook.price.repository.IngredientPriceSearchMappingRepository;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

/**
 * 매핑된 재료마다 네이버 쇼핑을 검색해 기준 단위당 가격을 NAVER_SHOPPING 출처로 저장한다.
 * 재료 하나가 실패해도 나머지는 계속 수집하고, 실패한 재료는 새 값을 저장하지 않아 마지막 값이 그대로 쓰인다.
 * API 호출 동안 DB 커넥션을 잡지 않도록 트랜잭션 없이 돌고, 저장은 재료마다 따로 커밋한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NaverPriceCollectService {

    private final IngredientPriceSearchMappingRepository mappingRepository;
    private final IngredientPriceRepository priceRepository;
    private final NaverShoppingClient client;
    private final NaverShoppingProperties properties;
    private final IngredientPriceCache priceCache;

    public CollectResult collect(LocalDateTime referencedAt) {
        if (!properties.isConfigured()) {
            log.warn("네이버 쇼핑 Client ID/Secret이 없어 가격 수집을 건너뛴다");
            return new CollectResult(0, 0, 0);
        }
        // shortcut: 매핑이 상한보다 많으면 매번 앞쪽 재료만 수집한다, 매핑이 늘면 마지막 수집 시각이 오래된 순으로 고른다.
        List<IngredientPriceSearchMapping> targets = mappingRepository.findAllEnabledWithIngredient().stream()
                .limit(properties.maxIngredientsPerRun()).toList();
        int saved = 0;
        int held = 0;
        int failed = 0;
        for (int i = 0; i < targets.size(); i++) {
            if (i > 0 && !pause()) {
                break;
            }
            switch (collectOne(targets.get(i), referencedAt)) {
                case SAVED -> saved++;
                case HELD -> held++;
                case FAILED -> failed++;
            }
        }
        CollectResult result = new CollectResult(saved, held, failed);
        log.info("네이버 쇼핑 가격 수집 완료: referencedAt={}, 대상={}, {}", referencedAt, targets.size(), result);
        return result;
    }

    private Outcome collectOne(IngredientPriceSearchMapping mapping, LocalDateTime referencedAt) {
        Long ingredientId = mapping.getIngredientId();
        try {
            Optional<BigDecimal> price = NaverPriceCalculator.medianPricePerBaseUnit(
                    client.search(mapping.getSearchQuery()), mapping, properties.minSamples());
            if (price.isEmpty()) {
                log.warn("가격 수집 실패(유효 상품 부족): ingredientId={}, query={}", ingredientId,
                        mapping.getSearchQuery());
                return Outcome.FAILED;
            }
            Optional<IngredientPrice> previous = priceRepository
                    .findFirstByIngredientIdAndSourceOrderByReferencedAtDesc(ingredientId, PriceSource.NAVER_SHOPPING);
            if (previous.isPresent() && exceedsChangeRate(previous.get().getPricePerBaseUnit(), price.get())) {
                log.warn("가격 저장 보류(직전 값 대비 변동 초과): ingredientId={}, previous={}, current={}",
                        ingredientId, previous.get().getPricePerBaseUnit(), price.get());
                return Outcome.HELD;
            }
            priceRepository.save(new IngredientPrice(mapping.getIngredient(), price.get(), referencedAt,
                    PriceSource.NAVER_SHOPPING));
            priceCache.put(ingredientId, price.get(), PriceSource.NAVER_SHOPPING, referencedAt);
            return Outcome.SAVED;
        } catch (RestClientException | DataAccessException e) {
            log.warn("가격 수집 실패: ingredientId={}, error={}", ingredientId, e.getMessage());
            return Outcome.FAILED;
        }
    }

    private boolean exceedsChangeRate(BigDecimal previous, BigDecimal current) {
        BigDecimal rate = current.subtract(previous).abs().divide(previous, MathContext.DECIMAL64);
        return rate.compareTo(properties.maxChangeRate()) > 0;
    }

    /** 호출 간격을 둔다. 종료 신호(인터럽트)를 받으면 false로 남은 재료를 건너뛴다. */
    private boolean pause() {
        try {
            Thread.sleep(properties.requestInterval().toMillis());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("가격 수집 중단: 인터럽트");
            return false;
        }
    }

    private enum Outcome { SAVED, HELD, FAILED }

    /** @param held 직전 값 대비 변동이 커서 저장을 보류한 재료 수 */
    public record CollectResult(int saved, int held, int failed) {
    }
}
