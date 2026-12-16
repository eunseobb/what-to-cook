package com.whattocook.community.dto;

import com.whattocook.community.domain.Comment;

/**
 * 댓글 등록 응답. 화면이 새로고침 없이 작성자와 댓글 수를 맞추도록 작성자 정보와 등록 뒤 전체 댓글 수를 함께 준다.
 * totalCount는 목록 응답과 같은 기준(삭제·숨김 제외 댓글·대댓글 수)이다.
 */
public record CommentCreateResponse(Long commentId, Long authorId, String authorNickname, long totalCount) {

    public static CommentCreateResponse of(Comment comment, long totalCount) {
        return new CommentCreateResponse(comment.getId(), comment.getUser().getId(), comment.getUser().getNickname(),
                totalCount);
    }
}
