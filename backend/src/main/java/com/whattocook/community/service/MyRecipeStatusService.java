package com.whattocook.community.service;

import com.whattocook.community.dto.MyRecipeStatusResponse;
import com.whattocook.community.repository.RecipeBookmarkRepository;
import com.whattocook.community.repository.RecipeLikeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 레시피 상세의 좋아요·저장 버튼 초기 상태. 상세 응답을 사용자와 무관하게 캐싱할 수 있도록 따로 조회한다.
 * 좋아요 여부는 like 전략(redis·lock)과 관계없이 recipe_like 행으로 판단한다. Redis에는 카운트 증감분만 있다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MyRecipeStatusService {

    private final RecipeLikeRepository recipeLikeRepository;
    private final RecipeBookmarkRepository recipeBookmarkRepository;

    public MyRecipeStatusResponse get(Long userId, Long recipeId) {
        return new MyRecipeStatusResponse(
                recipeLikeRepository.existsByUserIdAndRecipeId(userId, recipeId),
                recipeBookmarkRepository.existsByUserIdAndRecipeId(userId, recipeId));
    }
}
