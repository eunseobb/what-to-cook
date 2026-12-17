package com.whattocook.community.dto;

import com.whattocook.global.common.CursorPageResponse;
import java.util.List;

/**
 * 댓글 목록 응답. 공통 커서 페이지 필드에 전체 댓글 수를 더한다.
 *
 * @param totalCount 레시피의 댓글·대댓글 수. 삭제·숨김된 댓글은 세지 않는다.
 */
public record CommentPageResponse(List<CommentResponse> items, String nextCursor, boolean hasNext, long totalCount) {

    public static CommentPageResponse of(CursorPageResponse<CommentResponse> page, long totalCount) {
        return new CommentPageResponse(page.items(), page.nextCursor(), page.hasNext(), totalCount);
    }
}
