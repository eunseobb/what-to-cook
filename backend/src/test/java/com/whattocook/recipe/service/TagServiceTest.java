package com.whattocook.recipe.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import com.whattocook.recipe.domain.Difficulty;
import com.whattocook.recipe.domain.Tag;
import com.whattocook.recipe.domain.TagType;
import com.whattocook.recipe.repository.TagRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TagServiceTest {

    @Mock
    private TagRepository tagRepository;

    @InjectMocks
    private TagService tagService;

    private final Tag korean = new Tag(TagType.CUISINE, "한식");
    private final Tag easy = new Tag(TagType.DIFFICULTY, "초보");
    private final Tag normal = new Tag(TagType.DIFFICULTY, "중급");
    private final Tag hard = new Tag(TagType.DIFFICULTY, "고급");

    @Test
    @DisplayName("요청 태그의 난이도 태그는 모두 버리고 difficulty에 대응하는 난이도 태그 1개만 넣는다")
    void withDifficultyTag() {
        given(tagRepository.findByTypeAndName(TagType.DIFFICULTY, "고급")).willReturn(Optional.of(hard));

        assertThat(tagService.withDifficultyTag(List.of(korean, easy, normal), Difficulty.HARD))
                .containsExactly(korean, hard);
    }

    @Test
    @DisplayName("태그가 없어도 난이도 태그는 붙는다")
    void withDifficultyTagFromEmpty() {
        given(tagRepository.findByTypeAndName(TagType.DIFFICULTY, "중급")).willReturn(Optional.of(normal));

        assertThat(tagService.withDifficultyTag(List.of(), Difficulty.NORMAL)).containsExactly(normal);
    }

    @Test
    @DisplayName("난이도 태그 마스터가 없으면 저장하지 않는다")
    void withDifficultyTagMissingMaster() {
        given(tagRepository.findByTypeAndName(TagType.DIFFICULTY, "초보")).willReturn(Optional.empty());

        assertThatThrownBy(() -> tagService.withDifficultyTag(List.of(korean), Difficulty.EASY))
                .isInstanceOf(IllegalStateException.class);
    }
}
