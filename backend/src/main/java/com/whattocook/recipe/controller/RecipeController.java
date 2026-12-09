package com.whattocook.recipe.controller;

import com.whattocook.global.common.CursorPageResponse;
import com.whattocook.recipe.domain.RecipeSort;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.dto.RecipeCreateRequest;
import com.whattocook.recipe.dto.RecipeCreateResponse;
import com.whattocook.recipe.dto.RecipeDetailResponse;
import com.whattocook.recipe.dto.RecipeSummaryResponse;
import com.whattocook.recipe.dto.RecipeUpdateRequest;
import com.whattocook.recipe.service.RecipeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Recipe", description = "커뮤니티 레시피")
@Validated
@RestController
@RequestMapping("/api/recipes")
@RequiredArgsConstructor
public class RecipeController {

    private final RecipeService recipeService;

    @Operation(summary = "레시피 목록", description = """
            태그·기간·출처 필터와 정렬을 고른 커서 페이지네이션. 숨김·삭제된 레시피는 빠진다.
            로그인하면 알레르기 재료가 든 레시피를 뺀다.
            다음 페이지는 같은 조건에 응답의 nextCursor를 cursor로 보낸다. 커서 형식은 정렬마다 다르다.
            예: 둘러보기 탭 `?sort=POPULAR&days=7`, AI 섹션 `?source=AI_GENERATED`""")
    @GetMapping
    public CursorPageResponse<RecipeSummaryResponse> list(
            @AuthenticationPrincipal Long userId,
            @Parameter(description = "태그 id. 여러 개면 모두 가진 레시피만 (tag=1&tag=13)")
            @RequestParam(name = "tag", required = false) @Size(max = 10) List<Long> tagIds,
            @Parameter(description = "정렬: LATEST(최신순, 기본), POPULAR(좋아요 수)")
            @RequestParam(defaultValue = "LATEST") RecipeSort sort,
            @Parameter(description = "최근 N일 안에 작성된 레시피만 (생략 시 전체 기간)")
            @RequestParam(required = false) @Min(1) @Max(365) Integer days,
            @Parameter(description = "출처: COMMUNITY, AI_GENERATED (생략 시 전체)")
            @RequestParam(required = false) RecipeSource source,
            @Parameter(description = "이전 페이지의 nextCursor") @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return recipeService.list(tagIds, sort, days, source, userId, cursor, size);
    }

    @Operation(summary = "레시피 상세")
    @SecurityRequirements
    @GetMapping("/{recipeId}")
    public RecipeDetailResponse get(@AuthenticationPrincipal Long userId, @PathVariable Long recipeId) {
        return recipeService.get(recipeId, userId);
    }

    @Operation(summary = "레시피 등록", description = "이미지는 업로드가 끝난 URL만 받는다.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RecipeCreateResponse create(@AuthenticationPrincipal Long userId,
                                       @Valid @RequestBody RecipeCreateRequest request) {
        return new RecipeCreateResponse(recipeService.create(userId, request));
    }

    @Operation(summary = "AI 레시피를 내 레시피로 가져오기",
            description = "AI 생성 레시피를 내 커뮤니티 레시피로 복사한다. 편집은 응답 id로 레시피 수정 API를 쓴다.")
    @PostMapping("/{recipeId}/fork")
    @ResponseStatus(HttpStatus.CREATED)
    public RecipeCreateResponse fork(@AuthenticationPrincipal Long userId, @PathVariable Long recipeId) {
        return new RecipeCreateResponse(recipeService.forkAiRecipe(userId, recipeId));
    }

    @Operation(summary = "레시피 수정",description = "작성자만 가능. 보낸 필드만 바꾸고, 재료·단계·태그 목록은 보내면 통째로 교체한다.")
    @PatchMapping("/{recipeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@AuthenticationPrincipal Long userId, @PathVariable Long recipeId,
                       @Valid @RequestBody RecipeUpdateRequest request) {
        recipeService.update(userId, recipeId, request);
    }

    @Operation(summary = "레시피 삭제", description = "작성자만 가능.")
    @DeleteMapping("/{recipeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Long userId, @PathVariable Long recipeId) {
        recipeService.delete(userId, recipeId);
    }
}
