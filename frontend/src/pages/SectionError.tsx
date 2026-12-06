import { Link, useLocation } from 'react-router'
import { ApiError } from '../api/search'
import { sectionErrorMessage } from './recipeSections'

/** 섹션 목록 오류 안내. 로그인이 필요하면(401) 로그인 후 지금 화면으로 돌아오는 링크를 붙인다. */
export function SectionError({ error }: { error: unknown }) {
  const { pathname, search } = useLocation()
  return (
    <p className="home-section__notice">
      {sectionErrorMessage(error)}
      {error instanceof ApiError && error.status === 401 && (
        <>
          {' '}
          <Link className="home-section__all" to={`/login?redirect=${encodeURIComponent(pathname + search)}`}>
            로그인
          </Link>
        </>
      )}
    </p>
  )
}
