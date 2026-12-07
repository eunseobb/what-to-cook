import { BrowserRouter, Route, Routes } from 'react-router'
import { LoginPage } from './components/auth/LoginPage.tsx'
import { OAuthCallbackPage } from './components/auth/OAuthCallbackPage.tsx'
import { SignupPage } from './components/auth/SignupPage.tsx'
import { MyPage } from './components/mypage/MyPage.tsx'
import { RecipeEditorRoute } from './components/recipe-editor/RecipeEditorPage.tsx'
import { OnboardingPage } from './components/onboarding/OnboardingPage.tsx'
import { RecipeDetailRoute } from './components/recipe/RecipeDetail.tsx'
import { RecipeBrowse } from './components/recipe/RecipeBrowse.tsx'
import AppLayout from './layout/AppLayout.tsx'
import { AiRecommendationPage } from './pages/AiRecommendationPage.tsx'
import { HomePage } from './pages/HomePage.tsx'
import { RecipeListPage } from './pages/RecipeListPage.tsx'
import { SearchPage } from './pages/SearchPage.tsx'
import RequireAuth from './layout/RequireAuth.tsx'

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route element={<AppLayout />}>
          <Route index element={<HomePage />} />
          {/* 각 화면 내용은 해당 기능에서 채운다 */}
          <Route path="browse" element={<RecipeBrowse />} />
          <Route path="search" element={<SearchPage />} />
          <Route path="recommendations/ai" element={<AiRecommendationPage />} />
          <Route path="recipes" element={<RecipeListPage />} />
          <Route path="recipes/:recipeId" element={<RecipeDetailRoute />} />
          <Route element={<RequireAuth />}>
            <Route path="mypage" element={<MyPage />} />
          </Route>
        </Route>
        {/* 모바일에서 하단 탭바 없는 전체 화면 */}
        <Route element={<AppLayout hideTabBar />}>
          <Route path="login" element={<LoginPage />} />
          <Route path="signup" element={<SignupPage />} />
          <Route path="oauth/callback/:provider" element={<OAuthCallbackPage />} />
          <Route element={<RequireAuth />}>
            <Route path="onboarding" element={<OnboardingPage />} />
            <Route path="recipes/new" element={<RecipeEditorRoute />} />
            <Route path="recipes/:recipeId/edit" element={<RecipeEditorRoute />} />
          </Route>
        </Route>
      </Routes>
    </BrowserRouter>
  )
}
