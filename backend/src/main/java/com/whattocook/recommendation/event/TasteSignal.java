package com.whattocook.recommendation.event;

/** 취향 가중치를 올리는 행동과 그 크기(F3-2). 행동한 레시피의 태그마다 weight만큼 더한다. */
public enum TasteSignal {
    LIKE(3), BOOKMARK(2), VIEW(0.5), UPLOAD(3);

    private final double weight;

    TasteSignal(double weight) {
        this.weight = weight;
    }

    public double weight() {
        return weight;
    }
}
