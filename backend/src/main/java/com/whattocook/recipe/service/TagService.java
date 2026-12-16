package com.whattocook.recipe.service;

import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Tag;
import com.whattocook.recipe.domain.TagType;
import com.whattocook.recipe.dto.TagResponse;
import com.whattocook.recipe.repository.TagRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 태그 마스터 조회. 온보딩 선택지와 레시피 태그 선택지로 쓴다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TagService {

    private final TagRepository tagRepository;

    /** @param type 태그 종류. null이면 전체 */
    public List<TagResponse> list(TagType type) {
        return (type == null ? tagRepository.findAllByOrderByIdAsc() : tagRepository.findAllByTypeOrderByIdAsc(type))
                .stream().map(TagResponse::from).toList();
    }

    /**
     * 레시피 태그의 난이도 태그를 difficulty 컬럼에 맞춘다. DIFFICULTY 타입 태그는 버리고 difficulty에 대응하는 태그 1개를 넣는다.
     * 레시피를 저장하는 경로(등록·수정, AI 생성)가 모두 이 규칙을 쓴다.
     */
    public List<Tag> withDifficultyTag(Collection<Tag> tags, Difficulty difficulty) {
        List<Tag> synced = new ArrayList<>(tags.stream().filter(t -> t.getType() != TagType.DIFFICULTY).toList());
        synced.add(tagRepository.findByTypeAndName(TagType.DIFFICULTY, difficulty.getTagName())
                .orElseThrow(() -> new IllegalStateException("난이도 태그 마스터 없음: " + difficulty.getTagName())));
        return synced;
    }
}
