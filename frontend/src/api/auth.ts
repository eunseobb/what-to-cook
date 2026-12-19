import createClient from 'openapi-fetch'
import { API_BASE_URL, endSession, throwIfFailed, tokenStorage, type Schemas } from './client'
import type { paths } from './schema'

// 백엔드 AuthController(/api/auth)와 같은 모양.

export type SignupRequest = Schemas['SignupRequest']

// 로그인 전 요청이라 토큰 재발급·로그인 화면 이동을 하는 authFetch를 거치지 않는다
const publicApi = createClient<paths>({ baseUrl: API_BASE_URL })

// 백엔드 ErrorResponse의 message를 그대로 보여준다
const FAILED = '요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.'

export async function login(email: string, password: string) {
  const { data, error, response } = await publicApi.POST('/api/auth/login', { body: { email, password } })
  throwIfFailed(response, error, FAILED)
  tokenStorage.set(data!)
}

// 가입 API는 토큰을 주지 않으므로 가입 직후 로그인해 토큰을 받는다
export async function signup(request: SignupRequest) {
  const { error, response } = await publicApi.POST('/api/auth/signup', { body: request })
  throwIfFailed(response, error, FAILED)
  await login(request.email, request.password)
}

// 네트워크가 느려도 로그아웃이 막히지 않게, 이 기기의 토큰을 바로 지우고 서버 폐기는 뒤에서 보낸다
export function logout() {
  endSession()
}

// 로그인 후 돌아갈 경로. 외부 주소로 보내는 오픈 리다이렉트를 막기 위해 같은 사이트 경로만 허용한다.
export function safeRedirect(path: string | null) {
  return path && path.startsWith('/') && !path.startsWith('//') && !path.startsWith('/\\') ? path : '/'
}

// ---- 소셜 로그인 (카카오·Google, Authorization Code 방식) ----

export type SocialProvider = 'kakao' | 'google'

const OAUTH: Record<SocialProvider, { authorizeUrl: string; clientId: string | undefined; scope: string }> = {
  kakao: {
    authorizeUrl: 'https://kauth.kakao.com/oauth/authorize',
    clientId: import.meta.env.VITE_KAKAO_CLIENT_ID,
    scope: 'account_email profile_nickname',
  },
  google: {
    authorizeUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
    clientId: import.meta.env.VITE_GOOGLE_CLIENT_ID,
    scope: 'openid email profile',
  },
}

const OAUTH_STATE_KEY = 'oauthState'

export function isSocialProvider(value: string | undefined): value is SocialProvider {
  return value === 'kakao' || value === 'google'
}

// Client ID를 설정하지 않은 환경에서는 버튼을 비활성화한다
export function socialLoginEnabled(provider: SocialProvider) {
  return Boolean(OAUTH[provider].clientId)
}

// 백엔드는 자기 설정(KAKAO_REDIRECT_URI·GOOGLE_REDIRECT_URI)의 redirect URI로 코드를 교환하므로 이 값과 같아야 한다
function redirectUri(provider: SocialProvider) {
  return `${window.location.origin}/oauth/callback/${provider}`
}

/** 제공자 로그인 화면으로 보낸다. CSRF 방지용 state와 로그인 후 돌아갈 경로는 이 탭의 sessionStorage에 둔다. */
export function startSocialLogin(provider: SocialProvider, redirect: string | null) {
  const { authorizeUrl, clientId, scope } = OAUTH[provider]
  if (!clientId) return
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  const state = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  sessionStorage.setItem(OAUTH_STATE_KEY, JSON.stringify({ state, provider, redirect: safeRedirect(redirect) }))
  const params = new URLSearchParams({
    response_type: 'code',
    client_id: clientId,
    redirect_uri: redirectUri(provider),
    scope,
    state,
  })
  window.location.assign(`${authorizeUrl}?${params}`)
}

/** 콜백의 state가 이 탭에서 보낸 값과 같으면 돌아갈 경로를, 다르면 null을 준다. 저장한 state는 한 번 읽으면 지운다. */
export function consumeOAuthState(provider: SocialProvider, state: string | null): string | null {
  const raw = sessionStorage.getItem(OAUTH_STATE_KEY)
  sessionStorage.removeItem(OAUTH_STATE_KEY)
  try {
    const saved = raw ? (JSON.parse(raw) as { state?: string; provider?: string; redirect?: string }) : null
    if (!saved?.state || saved.state !== state || saved.provider !== provider) return null
    return safeRedirect(saved.redirect ?? null)
  } catch {
    return null
  }
}

/** 인가 코드를 백엔드에 보내 로그인한다. 처음 가입한 사용자면 true를 준다. */
export async function socialLogin(provider: SocialProvider, code: string) {
  const { data, error, response } = await publicApi.POST('/api/auth/oauth/{provider}', {
    params: { path: { provider } },
    body: { code },
  })
  throwIfFailed(response, error, FAILED)
  const { newUser, ...tokens } = data!
  tokenStorage.set(tokens)
  return newUser
}
