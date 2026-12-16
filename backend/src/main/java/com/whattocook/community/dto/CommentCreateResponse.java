package com.whattocook.community.dto;

import com.whattocook.community.domain.Comment;

/** 댓글 등록 응답. 화면이 새로고침 없이 작성자를 보여주도록 작성자 정보를 함께 준다. */
public record CommentCreateResponse(Long commentId, Long authorId, String authorNickname) {

    public static CommentCreateResponse from(Comment comment) {
        return new CommentCreateResponse(comment.getId(), comment.getUser().getId(), comment.getUser().getNickname());
    }
}
