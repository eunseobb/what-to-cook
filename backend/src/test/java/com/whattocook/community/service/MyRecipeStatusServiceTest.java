package com.whattocook.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import com.whattocook.community.dto.MyRecipeStatusResponse;
import com.whattocook.community.repository.RecipeBookmarkRepository;
import com.whattocook.community.repository.RecipeLikeRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MyRecipeStatusServiceTest {

    @Mock
    private RecipeLikeRepository recipeLikeRepository;
    @Mock
    private RecipeBookmarkRepository recipeBookmarkRepository;

    @InjectMocks
    private MyRecipeStatusService myRecipeStatusService;

    @Test
    @DisplayName("좋아요·저장 여부를 각각 recipe_like·recipe_bookmark 행으로 판단한다")
    void get() {
        given(recipeLikeRepository.existsByUserIdAndRecipeId(1L, 5L)).willReturn(true);
        given(recipeBookmarkRepository.existsByUserIdAndRecipeId(1L, 5L)).willReturn(false);

        assertThat(myRecipeStatusService.get(1L, 5L)).isEqualTo(new MyRecipeStatusResponse(true, false));
    }
}
