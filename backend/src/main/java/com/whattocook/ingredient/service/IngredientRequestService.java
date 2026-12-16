package com.whattocook.ingredient.service;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.ingredient.dto.IngredientRequestResponse;
import com.whattocook.ingredient.repository.IngredientRequestRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재료 마스터에 없는 재료의 추가 요청을 받는다. 같은 사용자의 같은 이름(정규화 기준)은 한 번만 쌓는다(멱등).
 * 이미 마스터에 있거나 별칭으로 매칭되면 저장하지 않고 그 재료를 돌려준다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class IngredientRequestService {

    /** normalized_name VARCHAR(30). 요청 DTO의 @Size(max = 30)과 같은 한도. */
    static final int MAX_NAME_LENGTH = 30;

    private final IngredientNormalizationService normalizationService;
    private final IngredientRequestRepository ingredientRequestRepository;
    private final IngredientRequestRateLimiter rateLimiter;

    public IngredientRequestResponse request(Long userId, String name) {
        // 매칭에 실패하면 기존대로 ingredient.unmatched 로그도 남는다.
        List<Ingredient> matched = normalizationService.normalize(List.of(name)).matched();
        if (!matched.isEmpty()) {
            Ingredient ingredient = matched.get(0);
            return IngredientRequestResponse.existing(ingredient.getId(), ingredient.getName());
        }
        // 소문자 변환이 문자를 늘릴 수 있어(İ → i̇) 원본 @Size와 별도로, 한도를 차감하기 전에 정규화 이름 길이를 본다.
        String normalized = Ingredient.normalize(name);
        if (normalized.codePointCount(0, normalized.length()) > MAX_NAME_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        // 마스터 조회는 세지 않고, 저장을 시도하는 요청만 센다(중복 요청 포함).
        if (!rateLimiter.tryAcquire(userId)) {
            throw new BusinessException(ErrorCode.INGREDIENT_REQUEST_RATE_LIMITED);
        }
        ingredientRequestRepository.insertIfAbsent(userId, name.strip(), normalized);
        return IngredientRequestResponse.requested();
    }
}
