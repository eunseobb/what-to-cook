import { useEffect, useRef } from 'react'
import { useNavigate, useParams, useSearchParams } from 'react-router'
import { consumeOAuthState, isSocialProvider, socialLogin } from '../../api/auth'
import './auth.css'

// 제공자가 돌려보낸 /oauth/callback/:provider?code=&state= 를 처리한다.
// 실패하면 로그인 화면으로 돌아가 오류 문구를 보여준다(시안 101:195 주석).
export function OAuthCallbackPage() {
  const navigate = useNavigate()
  const { provider } = useParams()
  const [params] = useSearchParams()
  // 인가 코드는 한 번만 쓸 수 있다. StrictMode가 effect를 두 번 실행해도 한 번만 보낸다.
  const started = useRef(false)

  useEffect(() => {
    if (started.current) return
    started.current = true

    // state 검증을 통과해 돌아갈 경로를 알면 로그인 화면에 넘겨, 다시 로그인했을 때 원래 화면으로 간다
    const fail = (error: string, redirect: string | null = null) => {
      const to = redirect === null ? '/login' : `/login?${new URLSearchParams({ redirect })}`
      navigate(to, { replace: true, state: { error } })
    }
    if (!isSocialProvider(provider)) return fail('지원하지 않는 로그인 방식이에요.')
    // state는 오류·취소 때도 지워야 하므로 먼저 꺼낸다
    const redirect = consumeOAuthState(provider, params.get('state'))
    // 사용자가 동의 화면에서 취소하면 제공자가 error(access_denied 등)를 붙여 돌려보낸다
    if (params.get('error')) return fail('소셜 로그인을 취소했어요.', redirect)
    const code = params.get('code')
    if (redirect === null || !code) return fail('로그인 요청을 확인하지 못했어요. 다시 시도해 주세요.')

    socialLogin(provider, code)
      .then((newUser) => navigate(newUser ? '/onboarding' : redirect, { replace: true }))
      // 서버 문구를 그대로 쓴다(A006이면 이메일 제공 동의가 필요하다고 안내한다)
      .catch((e: Error) => fail(e.message, redirect))
  }, [navigate, provider, params])

  return (
    <div className="auth auth--callback" role="status">
      <svg className="auth__spinner" width="40" height="40" viewBox="0 0 40 40" fill="none" aria-hidden="true">
        <circle cx="20" cy="20" r="17" strokeWidth="4" className="auth__spinner-track" />
        <path d="M20 3A17 17 0 0 1 37 20" strokeWidth="4" strokeLinecap="round" className="auth__spinner-arc" />
      </svg>
      <p className="auth__callback-title">로그인 중…</p>
      <p className="auth__callback-desc">잠시만 기다려 주세요.</p>
    </div>
  )
}
