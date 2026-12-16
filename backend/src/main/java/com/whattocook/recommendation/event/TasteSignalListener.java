package com.whattocook.recommendation.event;

import com.whattocook.recommendation.repository.TasteWeightRepository;
import com.whattocook.recommendation.service.RecommendationProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 행동 이벤트를 받아 태그 가중치에 반영한다. 커밋된 행동만 반영하고, 요청 스레드와 분리된 풀에서 돈다.
 * shortcut: 이벤트는 메모리에만 있어 서버가 내려가거나 풀이 넘치면 일부 신호가 사라진다, 유실이 문제가 되면 메시지 큐로 바꾼다.
 */
@Component
@Profile("!demo")
@RequiredArgsConstructor
public class TasteSignalListener {

    private final TasteWeightRepository tasteWeightRepository;
    private final RecommendationProperties properties;
    private final ViewSignalDailyLimiter viewSignalDailyLimiter;

    @Async(TasteSignalExecutorConfig.EXECUTOR)
    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(TasteSignalEvent event) {
        if (viewSignalDailyLimiter.shouldApply(event)) {
            persist(event, tasteWeightRepository, properties);
        }
    }

    static void persist(TasteSignalEvent event, TasteWeightRepository repository, RecommendationProperties properties) {
        repository.addWeight(event.userId(), event.recipeId(), event.signal().weight(),
                properties.behaviorHalfLife().toSeconds());
    }
}
