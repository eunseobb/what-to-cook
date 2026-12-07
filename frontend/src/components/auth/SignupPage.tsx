import { useState } from 'react'
import { flushSync } from 'react-dom'
import { useNavigate } from 'react-router'
import { signup } from '../../api/auth'
import { AuthField, AuthForm } from './AuthForm'
import { AuthDivider, SocialButtons } from './SocialLogin'

export function SignupPage() {
  const navigate = useNavigate()
  const [email, setEmail] = useState('')
  const [nickname, setNickname] = useState('')
  const [password, setPassword] = useState('')
  const [passwordConfirm, setPasswordConfirm] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState<string | null>(null)
  // 이메일 가입 입력칸은 접힌 채로 시작한다. 한 번 펼치면 제출 오류가 나도 접지 않는다.
  const [emailOpen, setEmailOpen] = useState(false)

  function toggleEmail() {
    // 펼친 직후 첫 입력칸으로 포커스를 옮기려고 렌더를 먼저 끝낸다
    flushSync(() => setEmailOpen((open) => !open))
    if (!emailOpen) document.getElementById('signup-email')?.focus()
  }

  // 비밀번호 확인은 화면에서만 검사한다. API는 이 값을 받지 않는다.
  const mismatch = passwordConfirm !== '' && passwordConfirm !== password

  async function handleSubmit() {
    if (mismatch) return
    setSubmitting(true)
    setError(null)
    try {
      await signup({ email, password, nickname })
      navigate('/onboarding', { replace: true })
    } catch (e) {
      setError((e as Error).message)
      setSubmitting(false)
    }
  }

  return (
    <AuthForm
      title="회원가입"
      description="가입하고 내 취향에 맞는 레시피를 추천받으세요."
      submitLabel="가입하기"
      submitting={submitting}
      error={error}
      onSubmit={handleSubmit}
      switchText="이미 계정이 있으신가요?"
      switchLink={{ to: '/login', label: '로그인' }}
      bodyId="signup-email-form"
      collapsed={!emailOpen}
      top={
        <>
          <SocialButtons />
          <AuthDivider />
          <button
            type="button"
            className="auth-toggle"
            aria-expanded={emailOpen}
            aria-controls="signup-email-form"
            onClick={toggleEmail}
          >
            <svg width="20" height="20" viewBox="0 0 20 20" fill="none" aria-hidden="true">
              <path
                d="M4.16667 4.16667H15.8333C16.7538 4.16667 17.5 4.91286 17.5 5.83333V14.1667C17.5 15.0871 16.7538 15.8333 15.8333 15.8333H4.16667C3.24619 15.8333 2.5 15.0871 2.5 14.1667V5.83333C2.5 4.91286 3.24619 4.16667 4.16667 4.16667Z"
                stroke="currentColor"
                strokeWidth="1.66667"
              />
              <path
                d="M2.5 5.83333L10 10.8333L17.5 5.83333"
                stroke="currentColor"
                strokeWidth="1.66667"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
            </svg>
            이메일로 회원가입
            <svg className="auth-toggle__chevron" width="20" height="20" viewBox="0 0 20 20" fill="none" aria-hidden="true">
              <path
                d="M5 12.5L10 7.5L15 12.5"
                stroke="currentColor"
                strokeWidth="1.66667"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
            </svg>
          </button>
        </>
      }
    >
      {/* 길이 제한은 백엔드 SignupRequest 검증과 같다 */}
      <AuthField
        id="signup-email"
        label="이메일"
        type="email"
        autoComplete="email"
        placeholder="example@email.com"
        required
        maxLength={255}
        value={email}
        onChange={(e) => setEmail(e.target.value)}
      />
      <AuthField
        id="signup-nickname"
        label="닉네임"
        autoComplete="nickname"
        placeholder="30자 이내"
        required
        maxLength={30}
        value={nickname}
        onChange={(e) => setNickname(e.target.value)}
      />
      <AuthField
        id="signup-password"
        label="비밀번호"
        type="password"
        autoComplete="new-password"
        placeholder="8~64자"
        hint="8자 이상 64자 이하로 입력하세요."
        required
        minLength={8}
        maxLength={64}
        value={password}
        onChange={(e) => setPassword(e.target.value)}
      />
      <AuthField
        id="signup-password-confirm"
        label="비밀번호 확인"
        type="password"
        autoComplete="new-password"
        placeholder="비밀번호 다시 입력"
        error={mismatch ? '비밀번호가 일치하지 않습니다.' : undefined}
        required
        value={passwordConfirm}
        onChange={(e) => setPasswordConfirm(e.target.value)}
      />
    </AuthForm>
  )
}
