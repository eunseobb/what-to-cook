package com.whattocook.community.controller;

import com.whattocook.community.dto.MyRecipeStatusResponse;
import com.whattocook.community.service.MyRecipeStatusService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Recipe My Status", description = "레시피에 대한 내 좋아요·저장 여부")
@RestController
@RequiredArgsConstructor
public class MyRecipeStatusController {

    private final MyRecipeStatusService myRecipeStatusService;

    @Operation(summary = "내 좋아요·저장 여부", description = "로그인 필요. 상세 화면의 좋아요·저장 버튼 초기 상태에 쓴다.")
    @GetMapping("/api/recipes/{recipeId}/me")
    public MyRecipeStatusResponse get(@AuthenticationPrincipal Long userId, @PathVariable Long recipeId) {
        return myRecipeStatusService.get(userId, recipeId);
    }
}
