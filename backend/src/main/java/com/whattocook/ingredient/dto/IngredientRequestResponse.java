package com.whattocook.ingredient.dto;

/**
 * 재료 추가 요청 결과.
 *
 * @param status     REQUESTED: 요청을 받았다(이미 요청한 이름이어도 같다). EXISTING: 이미 마스터에 있어 요청하지 않았다.
 * @param ingredient EXISTING일 때 매칭된 표준 재료, REQUESTED면 null
 */
public record IngredientRequestResponse(Status status, IngredientAutocompleteResponse ingredient) {

    public enum Status { REQUESTED, EXISTING }

    public static IngredientRequestResponse requested() {
        return new IngredientRequestResponse(Status.REQUESTED, null);
    }

    public static IngredientRequestResponse existing(Long id, String name) {
        return new IngredientRequestResponse(Status.EXISTING, new IngredientAutocompleteResponse(id, name));
    }
}
