import type { ComponentType } from 'react'
import { socialLoginEnabled, startSocialLogin, type SocialProvider } from '../../api/auth'
import './auth.css'

export function AuthDivider() {
  return (
    <div className="auth-divider">
      <span className="auth-divider__label">또는</span>
    </div>
  )
}

// 로고는 시안의 브랜드 심볼을 그대로 옮긴 인라인 SVG다. 카카오 심볼 색은 CSS(--color-kakao-symbol)가 정한다.
function KakaoLogo() {
  return (
    <svg width="20" height="20" viewBox="0 0 20 20" aria-hidden="true">
      <path
        d="M10 2.5C5.3 2.5 1.5 5.5 1.5 9.2C1.5 11.6 3.1 13.7 5.5 14.9L4.5 18.5C4.4 18.8 4.8 19.1 5.1 18.9L9.4 16.1C9.6 16.1 9.8 16.1 10 16.1C14.7 16.1 18.5 13.1 18.5 9.3C18.5 5.5 14.7 2.5 10 2.5Z"
        fill="currentColor"
      />
    </svg>
  )
}

function GoogleLogo() {
  // G 로고는 이미지 에셋과 같다. 네 가지 색은 Google 브랜드 가이드가 고정한 값이라 토큰으로 빼지 않는다.
  return (
    <svg width="20" height="20" viewBox="0 0 20 20" aria-hidden="true">
      <path
        d="M10 3.95833C11.475 3.95833 12.7958 4.46667 13.8375 5.45833L16.6917 2.60417C14.9583 0.991667 12.6958 2.38419e-07 10 2.38419e-07C6.09167 2.38419e-07 2.7125 2.24167 1.06667 5.50833L4.39167 8.0875C5.17917 5.71667 7.39167 3.95833 10 3.95833Z"
        fill="#EA4335"
      />
      <path
        d="M19.575 10.2292C19.575 9.575 19.5125 8.94167 19.4167 8.33333H10V12.0917H15.3917C15.15 13.325 14.45 14.375 13.4 15.0833L16.6208 17.5833C18.5 15.8417 19.575 13.2667 19.575 10.2292Z"
        fill="#4285F4"
      />
      <path
        d="M4.3875 11.9125C4.1875 11.3083 4.07083 10.6667 4.07083 10C4.07083 9.33333 4.18333 8.69167 4.3875 8.0875L1.0625 5.50833C0.383334 6.85833 2.38419e-07 8.38333 2.38419e-07 10C2.38419e-07 11.6167 0.383334 13.1417 1.06667 14.4917L4.3875 11.9125Z"
        fill="#FBBC05"
      />
      <path
        d="M10 20C12.7 20 14.9708 19.1125 16.6208 17.5792L13.4 15.0792C12.5042 15.6833 11.35 16.0375 10 16.0375C7.39167 16.0375 5.17917 14.2792 4.3875 11.9083L1.0625 14.4875C2.7125 17.7583 6.09167 20 10 20Z"
        fill="#34A853"
      />
    </svg>
  )
}

const BUTTONS: { provider: SocialProvider; label: string; Logo: ComponentType }[] = [
  { provider: 'kakao', label: '카카오로 시작하기', Logo: KakaoLogo },
  { provider: 'google', label: 'Google로 시작하기', Logo: GoogleLogo },
]

/** 카카오·Google 로그인 버튼. 처음 쓰는 계정이면 백엔드가 가입까지 처리한다. divider면 버튼 위에 "또는"을 둔다. */
export function SocialButtons({ redirect = null, divider = false }: { redirect?: string | null; divider?: boolean }) {
  return (
    <div className="auth-social">
      {divider && <AuthDivider />}
      {BUTTONS.map(({ provider, label, Logo }) => {
        const enabled = socialLoginEnabled(provider)
        return (
          <button
            key={provider}
            type="button"
            className={`auth-social__button auth-social__button--${provider}`}
            disabled={!enabled}
            title={enabled ? undefined : '아직 사용할 수 없는 로그인 방식이에요.'}
            onClick={() => startSocialLogin(provider, redirect)}
          >
            <Logo />
            {label}
          </button>
        )
      })}
    </div>
  )
}
