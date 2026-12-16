package com.whattocook.recommendation.event;

import com.whattocook.recommendation.repository.TasteWeightRepository;
import com.whattocook.recommendation.service.RecommendationProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@Profile("demo")
@RequiredArgsConstructor
class DemoTasteSignalListener {

    private final TasteWeightRepository repository;
    private final RecommendationProperties properties;
    private final ViewSignalDailyLimiter viewSignalDailyLimiter;

    /** Apply the event while the originating request still holds its account lock. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void on(TasteSignalEvent event) {
        if (viewSignalDailyLimiter.shouldApply(event)) {
            TasteSignalListener.persist(event, repository, properties);
        }
    }
}
