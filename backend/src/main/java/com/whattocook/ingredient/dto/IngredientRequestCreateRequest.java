package com.whattocook.ingredient.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param name 요청할 재료 이름. 앞뒤 공백은 제거해서 저장한다. */
public record IngredientRequestCreateRequest(@NotBlank @Size(max = 30) String name) {
}
