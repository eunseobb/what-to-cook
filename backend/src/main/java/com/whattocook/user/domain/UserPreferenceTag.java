package com.whattocook.user.domain;

import com.whattocook.global.common.BaseTimeEntity;
import com.whattocook.recipe.domain.Tag;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 온보딩에서 고른 선호 태그와 가중치. 행동 기반 가중치(F3-2)는 user_behavior_tag_weight에 따로 쌓고,
 * 취향 점수는 두 가중치를 합쳐 계산한다(TasteWeightRepository).
 */
@Getter
@Entity
@Table(name = "user_preference_tag")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserPreferenceTag extends BaseTimeEntity {

    /** 온보딩에서 고른 태그의 초기 가중치 */
    public static final double ONBOARDING_WEIGHT = 1.0;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tag_id", nullable = false)
    private Tag tag;

    @Column(nullable = false)
    private double weight;

    public UserPreferenceTag(User user, Tag tag, double weight) {
        this.user = user;
        this.tag = tag;
        this.weight = weight;
    }
}
