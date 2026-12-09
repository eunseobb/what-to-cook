package com.whattocook.recommendation.event;

/** 사용자가 레시피에 취향 신호가 되는 행동을 했다. 발행한 트랜잭션이 커밋된 뒤 비동기로 반영한다. */
public record TasteSignalEvent(Long userId, Long recipeId, TasteSignal signal) {
}
