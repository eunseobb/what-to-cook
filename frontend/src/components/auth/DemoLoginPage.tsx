import { useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { safeRedirect } from '../../api/auth'
import { checkDemoSession, tokenStorage, type Tokens } from '../../api/client'
import { AuthForm } from './AuthForm'
import cabbage from './assets/demo-cabbage.png'

const messages = {
  ready: ['로그인하면 사용 가능한 테스트 계정이 자동으로 배정돼요.', '체험 시작'],
  loading: ['테스트 계정을 찾고 있어요. 잠시 기다려 주세요.', '계정 배정 중…'],
  full: ['테스트 계정 10개가 모두 사용 중이에요. 잠시 후 다시 시도해 주세요.', '다시 시도'],
  resetting: ['반환된 테스트 계정을 초기화하고 있어요. 잠시 후 다시 시도해 주세요.', '다시 시도'],
  expired: ['체험 시간이 끝났어요. 새 테스트 계정으로 다시 시작할 수 있어요.', '다시 시작'],
  unavailable: ['지금 테스트 계정에 연결할 수 없어요. 잠시 후 다시 시도해 주세요.', '다시 시도'],
} as const

export function DemoLoginPage() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const [state, setState] = useState<keyof typeof messages>(params.has('demoExpired') ? 'expired' : 'ready')
  const submitting = useRef(false)
  const requestId = useRef<string | null>(null)

  async function start() {
    // A synchronous guard also covers clicks before React renders the disabled button.
    if (submitting.current) return
    submitting.current = true
    setState('loading')
    try {
      const signedIn = await withLoginLock(async () => {
        if (tokenStorage.get()) {
          const response = await checkDemoSession()
          if (response.ok) return true
          if (response.status !== 401) {
            setState('unavailable')
            return false
          }
          setState('expired')
          return false
        }

        const response = await fetch('/api/auth/demo/login', {
          method: 'POST',
          headers: { 'Idempotency-Key': requestId.current ??= crypto.randomUUID() },
        })
        if (response.ok) {
          tokenStorage.set(await response.json() as Tokens)
          // Keep the key until the tokens are stored: a retry after a lost body gets the same session back.
          requestId.current = null
          return true
        }
        const error = await response.json().catch(() => null) as { code?: string } | null
        // Only these codes prove the key holds no account; A009, 429 and proxy errors may hide a completed allocation.
        if (error?.code && ['A008', 'A012', 'A013'].includes(error.code)) requestId.current = null
        setState(error?.code === 'A008' ? 'full' : error?.code === 'A012' ? 'resetting' : 'unavailable')
        return false
      })
      if (signedIn) navigate(safeRedirect(params.get('redirect')), { replace: true })
    } catch {
      setState('unavailable')
    } finally {
      submitting.current = false
    }
  }

  const [description, label] = messages[state]
  return (
    <AuthForm
      title="테스트 로그인"
      description={description}
      submitLabel={label}
      submitting={state === 'loading'}
      onSubmit={start}
      error={null}
      demo
      announceDescription
      headingVisual={<img className="auth__mascot" src={cabbage} alt="" width={64} height={64} />}
      bottom={
        <section className="auth__demo-notice" aria-labelledby="demo-notice-title">
          <h2 id="demo-notice-title">체험 전 확인하세요</h2>
          <p>로그아웃하거나 세션이 만료되면 체험 데이터가 초기화돼요.</p>
          <p>실제 개인정보나 알레르기 정보는 입력하지 마세요.</p>
          <p>AI 생성 레시피는 조리 전 재료와 안전성을 직접 확인하세요.</p>
        </section>
      }
    />
  )
}

function withLoginLock(action: () => Promise<boolean>) {
  return navigator.locks ? navigator.locks.request('wtc-demo-login', action) : action()
}
