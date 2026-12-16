package com.whattocook.ingredient.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.domain.IngredientCategory;
import com.whattocook.ingredient.dto.IngredientRequestResponse;
import com.whattocook.ingredient.repository.IngredientRequestRepository;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IngredientRequestServiceTest {

    @Mock
    private IngredientNormalizationService normalizationService;
    @Mock
    private IngredientRequestRepository ingredientRequestRepository;
    @Mock
    private IngredientRequestRateLimiter rateLimiter;
    @InjectMocks
    private IngredientRequestService service;

    @Test
    @DisplayName("마스터·별칭에 매칭되면 저장하지 않고 한도도 세지 않는다")
    void existingIngredient() {
        Ingredient greenOnion = Ingredient.builder().name("대파").category(IngredientCategory.VEGETABLE).baseUnit("g")
                .aliases(List.of("파")).build();
        given(normalizationService.normalize(List.of("파")))
                .willReturn(new IngredientNormalizationResult(List.of(greenOnion), List.of()));

        IngredientRequestResponse response = service.request(1L, "파");

        assertThat(response.status()).isEqualTo(IngredientRequestResponse.Status.EXISTING);
        assertThat(response.ingredient().name()).isEqualTo("대파");
        verifyNoInteractions(rateLimiter, ingredientRequestRepository);
    }

    @Test
    @DisplayName("없는 재료는 앞뒤 공백을 지운 이름과 정규화 이름으로 저장한다")
    void requestNewIngredient() {
        given(normalizationService.normalize(any())).willReturn(new IngredientNormalizationResult(List.of(), List.of("고수 잎")));
        given(rateLimiter.tryAcquire(1L)).willReturn(true);

        IngredientRequestResponse response = service.request(1L, " 고수 잎 ");

        assertThat(response.status()).isEqualTo(IngredientRequestResponse.Status.REQUESTED);
        verify(ingredientRequestRepository).insertIfAbsent(1L, "고수 잎", "고수잎");
    }

    @Test
    @DisplayName("정규화하며 30자를 넘게 된 이름은 한도를 차감하기 전에 C001(400)로 거절한다")
    void normalizedNameTooLong() {
        String name = "İ".repeat(30); // 원본 30자, 소문자 변환 후 60자
        given(normalizationService.normalize(any())).willReturn(new IngredientNormalizationResult(List.of(), List.of(name)));

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> service.request(1L, name))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE));
        verifyNoInteractions(rateLimiter, ingredientRequestRepository);
    }

    @Test
    @DisplayName("한도를 넘으면 I001로 거절하고 저장하지 않는다")
    void rateLimited() {
        given(normalizationService.normalize(any())).willReturn(new IngredientNormalizationResult(List.of(), List.of("고수")));
        given(rateLimiter.tryAcquire(1L)).willReturn(false);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> service.request(1L, "고수"))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INGREDIENT_REQUEST_RATE_LIMITED));
        verify(ingredientRequestRepository, never()).insertIfAbsent(anyLong(), anyString(), anyString());
    }
}
