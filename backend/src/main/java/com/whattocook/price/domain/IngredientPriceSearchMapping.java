package com.whattocook.price.domain;

import com.whattocook.global.common.BaseTimeEntity;
import com.whattocook.ingredient.domain.Ingredient;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.util.Arrays;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 네이버 쇼핑 가격 수집 매핑: 재료별 검색어와 검색 결과를 거르는 기준.
 */
@Getter
@Entity
@Table(name = "ingredient_price_search_mapping")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IngredientPriceSearchMapping extends BaseTimeEntity {

    @Id
    @Column(name = "ingredient_id")
    private Long ingredientId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ingredient_id")
    private Ingredient ingredient;

    @Column(name = "search_query", nullable = false, length = 100)
    private String searchQuery;

    /** 검색 결과 category1~4 중 하나와 같아야 하는 이름. null이면 거르지 않는다. */
    @Column(name = "category_keyword", length = 50)
    private String categoryKeyword;

    /** 상품명에 들어 있으면 거르는 단어, '|'로 구분 */
    @Column(name = "exclude_keywords", length = 200)
    private String excludeKeywords;

    @Column(nullable = false)
    private boolean enabled = true;

    public IngredientPriceSearchMapping(Ingredient ingredient, String searchQuery, String categoryKeyword,
                                        String excludeKeywords) {
        this.ingredient = ingredient;
        this.searchQuery = searchQuery;
        this.categoryKeyword = categoryKeyword;
        this.excludeKeywords = excludeKeywords;
    }

    public List<String> excludeKeywordList() {
        return excludeKeywords == null || excludeKeywords.isBlank() ? List.of()
                : Arrays.stream(excludeKeywords.split("\\|")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
