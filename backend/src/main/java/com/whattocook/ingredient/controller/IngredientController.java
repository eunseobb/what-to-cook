package com.whattocook.ingredient.controller;

import com.whattocook.ingredient.dto.IngredientAutocompleteResponse;
import com.whattocook.ingredient.dto.IngredientRequestCreateRequest;
import com.whattocook.ingredient.dto.IngredientRequestResponse;
import com.whattocook.ingredient.service.IngredientAutocompleteService;
import com.whattocook.ingredient.service.IngredientRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Ingredient", description = "재료")
@Validated
@RestController
@RequestMapping("/api/ingredients")
@RequiredArgsConstructor
public class IngredientController {

    private final IngredientAutocompleteService autocompleteService;
    private final IngredientRequestService requestService;

    @Operation(summary = "재료 자동완성", description = "이름·별칭의 접두어로 표준 재료를 최대 10개 찾는다. 공백·대소문자는 무시한다.")
    @GetMapping("/autocomplete")
    public List<IngredientAutocompleteResponse> autocomplete(@RequestParam String q) {
        return autocompleteService.autocomplete(q);
    }

    @Operation(summary = "재료 ID로 조회", description = "검색 화면 URL의 재료 ID를 칩 이름으로 바꿀 때 쓴다. 요청 순서대로 주고, 없는 ID는 뺀다.")
    @GetMapping
    public List<IngredientAutocompleteResponse> findByIds(@RequestParam("id") @NotEmpty @Size(max = 30) List<Long> ids) {
        return autocompleteService.findByIds(ids);
    }

    @Operation(summary = "재료 추가 요청",
            description = "마스터에 없는 재료를 요청한다(로그인 필요). 이미 마스터에 있거나 별칭으로 매칭되면 저장하지 않고 "
                    + "status=EXISTING과 해당 재료를 준다. 같은 이름을 다시 요청해도 한 번만 쌓이고 REQUESTED를 준다. "
                    + "사용자별 하루 한도를 넘으면 429(I001)를 준다.")
    @PostMapping("/requests")
    public IngredientRequestResponse request(@AuthenticationPrincipal Long userId,
                                             @Valid @RequestBody IngredientRequestCreateRequest request) {
        return requestService.request(userId, request.name());
    }
}
