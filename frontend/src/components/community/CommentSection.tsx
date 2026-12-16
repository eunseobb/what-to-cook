import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import { errorMessage } from '../../api/client'
import { createComment, fetchComments, type CommentItem, type CommentPage } from '../../api/community'
import { ReportButton } from './ReportButton'
import './community.css'

const relativeTime = new Intl.RelativeTimeFormat('ko', { numeric: 'always' })
const UNITS: [Intl.RelativeTimeFormatUnit, number][] = [
  ['year', 31_536_000],
  ['month', 2_592_000],
  ['day', 86_400],
  ['hour', 3_600],
  ['minute', 60],
]

/** "2일 전", "5시간 전"처럼 보여준다. 1분 미만은 "방금 전". */
function timeAgo(iso: string) {
  const seconds = (Date.parse(iso) - Date.now()) / 1000
  for (const [unit, size] of UNITS) {
    if (Math.abs(seconds) >= size) return relativeTime.format(Math.trunc(seconds / size), unit)
  }
  return '방금 전'
}

/** 댓글 입력창. 등록에 성공하면 비운다. */
function CommentForm({ placeholder, onSubmit }: { placeholder: string; onSubmit: (content: string) => Promise<boolean> }) {
  const [content, setContent] = useState('')
  const [sending, setSending] = useState(false)

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    const trimmed = content.trim()
    if (!trimmed) return
    setSending(true)
    if (await onSubmit(trimmed)) setContent('')
    setSending(false)
  }

  return (
    <form className="comment-form" onSubmit={handleSubmit}>
      <input
        className="comment-form__field"
        value={content}
        onChange={(e) => setContent(e.target.value)}
        placeholder={placeholder}
        aria-label={placeholder}
        maxLength={500}
      />
      <button type="submit" className="comment-form__submit" disabled={sending || !content.trim()}>
        등록
      </button>
    </form>
  )
}

interface CommentRowProps {
  comment: CommentItem
  reply?: boolean
  onReply?: () => void
}

function CommentRow({ comment, reply = false, onReply }: CommentRowProps) {
  const className = `comment${reply ? ' comment--reply' : ''}`
  if (comment.deleted || comment.hidden) {
    return (
      <li className={className}>
        <p className="comment__removed">{comment.deleted ? '삭제된 댓글입니다.' : '숨겨진 댓글입니다.'}</p>
      </li>
    )
  }
  return (
    <li className={className}>
      <p className="comment__head">
        {reply && (
          <span className="comment__arrow" aria-hidden="true">
            ↳
          </span>
        )}
        <strong className="comment__author">{comment.authorNickname}</strong>
        <time className="comment__time" dateTime={comment.createdAt}>
          {timeAgo(comment.createdAt)}
        </time>
      </p>
      <p className="comment__content">{comment.content}</p>
      <p className="comment__actions">
        {onReply && (
          <>
            <button type="button" onClick={onReply}>
              답글 달기
            </button>
            {' · '}
          </>
        )}
        <ReportButton targetType="COMMENT" targetId={comment.id} />
      </p>
    </li>
  )
}

/** 댓글·대댓글(1단계) 목록과 입력. 최상위 댓글을 오래된 순으로 커서 페이지네이션한다. */
export function CommentSection({ recipeId }: { recipeId: number }) {
  const [comments, setComments] = useState<CommentItem[]>([])
  const [nextCursor, setNextCursor] = useState<string | null>(null)
  const [totalCount, setTotalCount] = useState(0)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [replyTo, setReplyTo] = useState<number | null>(null)
  // 목록 요청 순번. 마지막 등록 전에 시작된 목록 응답은 등록을 세지 못했을 수 있어 totalCount를 덮지 않는다.
  const requestSeq = useRef(0)
  const lastSubmitSeq = useRef(0)

  const applyCount = useCallback((count: number, seq: number) => {
    if (seq > lastSubmitSeq.current) setTotalCount(count)
  }, [])

  const applyPage = useCallback((page: CommentPage, append: boolean, seq: number) => {
    // 등록하며 먼저 붙여 둔 내 댓글은 늦게 온 첫 페이지가 덮어쓰지 않게 뒤에 남기고, '더 보기'로 다시 오면 거른다
    setComments((prev) => {
      if (!append) {
        const loaded = new Set(page.items.map((c) => c.id))
        return [...page.items, ...prev.filter((c) => !loaded.has(c.id))]
      }
      const seen = new Set(prev.map((c) => c.id))
      return [...prev, ...page.items.filter((c) => !seen.has(c.id))]
    })
    setNextCursor(page.hasNext ? page.nextCursor : null)
    applyCount(page.totalCount, seq)
    setError(null)
  }, [applyCount])

  async function loadMore(cursor: string) {
    setLoading(true)
    const seq = ++requestSeq.current
    try {
      applyPage(await fetchComments(recipeId, cursor), true, seq)
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    let ignore = false
    const seq = ++requestSeq.current
    fetchComments(recipeId)
      .then((page) => !ignore && applyPage(page, false, seq))
      .catch((e: unknown) => !ignore && setError(errorMessage(e)))
      .finally(() => !ignore && setLoading(false))
    return () => {
      ignore = true
    }
  }, [recipeId, applyPage])

  async function submit(content: string, parentId?: number) {
    try {
      const { commentId: id, authorId, authorNickname } = await createComment(recipeId, content, parentId)
      // 오래된 순 목록이라 첫 페이지를 다시 받으면 새 댓글이 안 보일 수 있어, 응답으로 목록·스레드 끝에 바로 붙인다.
      const mine: CommentItem = {
        id,
        content,
        authorId,
        authorNickname,
        deleted: false,
        hidden: false,
        createdAt: new Date().toISOString(),
        replies: [],
      }
      // 등록 응답보다 먼저 온 목록에 이미 있으면 조회 항목을 그대로 둔다
      const add = (list: CommentItem[]) => (list.some((c) => c.id === id) ? list : [...list, mine])
      setComments((prev) =>
        parentId === undefined
          ? add(prev)
          : prev.map((c) => (c.id === parentId ? { ...c, replies: add(c.replies) } : c)),
      )
      // +1 하면 등록을 이미 센 목록 응답과 겹쳐 두 번 셀 수 있어, 등록 뒤 첫 페이지를 다시 받아 개수만 맞춘다
      lastSubmitSeq.current = ++requestSeq.current
      const seq = ++requestSeq.current
      fetchComments(recipeId)
        .then((page) => applyCount(page.totalCount, seq))
        .catch(() => {}) // 개수만 못 맞춘 것이라 등록 성공 흐름은 막지 않는다
      setReplyTo(null)
      return true
    } catch (e) {
      window.alert(errorMessage(e))
      return false
    }
  }

  return (
    <section className="comments" aria-labelledby="comments-title">
      <h2 id="comments-title" className="comments__title">
        댓글 {totalCount}
      </h2>
      <CommentForm placeholder="댓글을 남겨 주세요" onSubmit={(content) => submit(content)} />
      {error && (
        <p className="comments__error" role="alert">
          {error}
        </p>
      )}
      <ul className="comments__list" aria-busy={loading}>
        {comments.map((comment) => (
          <li key={comment.id} className="comments__thread">
            <ul>
              <CommentRow
                comment={comment}
                onReply={
                  comment.deleted || comment.hidden
                    ? undefined
                    : () => setReplyTo(replyTo === comment.id ? null : comment.id)
                }
              />
              {comment.replies.map((r) => (
                <CommentRow key={r.id} comment={r} reply />
              ))}
            </ul>
            {replyTo === comment.id && (
              <div className="comments__reply-form">
                <CommentForm placeholder="답글을 남겨 주세요" onSubmit={(content) => submit(content, comment.id)} />
              </div>
            )}
          </li>
        ))}
      </ul>
      {nextCursor && (
        <button type="button" className="comments__more" disabled={loading} onClick={() => loadMore(nextCursor)}>
          댓글 더 보기
        </button>
      )}
    </section>
  )
}
