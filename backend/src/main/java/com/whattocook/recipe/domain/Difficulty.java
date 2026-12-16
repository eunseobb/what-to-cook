package com.whattocook.recipe.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum Difficulty {
    EASY("초보"),
    NORMAL("중급"),
    HARD("고급");

    /** 이 난이도에 대응하는 DIFFICULTY 타입 태그 이름(V3 태그 시드) */
    private final String tagName;
}
