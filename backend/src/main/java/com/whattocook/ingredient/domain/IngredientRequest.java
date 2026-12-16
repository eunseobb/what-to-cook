package com.whattocook.ingredient.domain;

import com.whattocook.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 재료 마스터에 없는 재료의 추가 요청. (user, normalizedName)으로 유일하다.
 * 저장은 IngredientRequestRepository.insertIfAbsent로 하고, 이 엔티티는 조회용이다.
 */
@Getter
@Entity
@Table(name = "ingredient_request",
        uniqueConstraints = @UniqueConstraint(name = "uk_ingredient_request_user_name",
                columnNames = {"user_id", "normalized_name"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IngredientRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** 사용자가 입력한 이름(앞뒤 공백 제거) */
    @Column(nullable = false, length = 30)
    private String name;

    /** Ingredient.normalize 규칙으로 정규화한 이름. 중복 판단과 운영자 집계에 쓴다. */
    @Column(name = "normalized_name", nullable = false, length = 30)
    private String normalizedName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
