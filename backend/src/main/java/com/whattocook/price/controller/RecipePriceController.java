package com.whattocook.price.controller;

import com.whattocook.price.dto.RecipePriceResponse;
import com.whattocook.price.service.RecipePriceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Price", description = "재료 예상 금액")
@Validated
@RestController
@RequiredArgsConstructor
public class RecipePriceController {

    private final RecipePriceService recipePriceService;

    @Operation(summary = "레시피 예상 금액", description = """
            레시피 분량을 재료 기준 단위로 환산해 전체 재료비와 부족한 재료 구매비를 계산한다(근사치, "약 ○○원").
            보유 재료는 검색 화면과 같은 ingredient 파라미터로 보낸다. 기본 양념은 부족한 재료에서 뺀다.
            가격 정보가 없거나 분량을 환산하지 못한 재료는 계산에서 빠지고 unpricedCount와 재료별 status로 알린다.""")
    @SecurityRequirements
    @GetMapping("/api/recipes/{recipeId}/price")
    public RecipePriceResponse get(
            @PathVariable Long recipeId,
            @Parameter(description = "보유 재료 id (ingredient=1&ingredient=5)")
            @RequestParam(name = "ingredient", required = false) @Size(max = 50) List<Long> ownedIngredientIds) {
        return recipePriceService.calculate(recipeId, ownedIngredientIds);
    }
}
