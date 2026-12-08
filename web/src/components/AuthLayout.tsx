import type { ReactNode } from 'react'
import { useTheme } from '../lib/theme'
import { BrandLogo, Icons } from './icons'

/** 로그인·Claude 허락 화면 제목·큰 단추(목업 .panel h2 · .btn.primary 46px, 알약) */
export const AUTH_TITLE = 'text-[28px] font-semibold tracking-[-0.6px]'
export const AUTH_PRIMARY =
  'flex h-[46px] w-full items-center justify-center gap-2 rounded-full bg-primary text-base font-semibold text-on-primary hover:bg-primary-hover disabled:opacity-60'
export const AUTH_SECONDARY =
  'flex h-[46px] w-full items-center justify-center gap-2 rounded-full border border-border-strong bg-card text-base font-semibold text-body hover:bg-surface disabled:opacity-60'

/**
 * 로그인 목업 S01의 2패널: 왼쪽 브랜드 소개(폭 760 이하에서는 숨김), 오른쪽 본문.
 * 로그인 화면과 Claude 허락 화면(목업 workbrain-oauth-consent.html)이 같이 쓴다
 */
export function AuthLayout({ title, sub, extra, children }: { title: ReactNode; sub: ReactNode; extra?: ReactNode; children: ReactNode }) {
  const { toggle } = useTheme()
  return (
    <div className="grid min-h-screen min-[761px]:grid-cols-2">
      <button
        type="button"
        aria-label="테마 전환"
        onClick={toggle}
        className="fixed top-4 right-4 z-40 grid size-[38px] place-items-center rounded-md border border-border bg-card text-muted shadow-sm hover:text-ink"
      >
        <Icons.theme />
      </button>

      {/* 목업 .hero: 은은한 배경 + 흐린 보라·초록 원 두 개 */}
      <aside className="relative hidden items-center justify-center overflow-hidden p-12 min-[761px]:flex" style={{ background: 'var(--hero-bg)' }}>
        <div className="pointer-events-none absolute -top-[60px] -right-[60px] size-[340px] rounded-full opacity-[.22] blur-[80px]" style={{ background: 'var(--g-purple)' }} />
        <div className="pointer-events-none absolute -bottom-[70px] -left-[50px] size-[300px] rounded-full opacity-20 blur-[80px]" style={{ background: 'var(--g-green)' }} />
        <div className="relative z-10 max-w-[420px]">
          <div className="mb-8 flex items-center gap-3">
            <BrandLogo size={48} />
            <div className="leading-[1.1]">
              <div className="text-[26px] font-extrabold tracking-[-0.15px] text-ink">WorkBrain</div>
              <div className="mt-0.5 font-hand text-[22px] text-muted">일의 기억</div>
            </div>
          </div>
          <h1 className="mb-4 text-[38px] leading-[1.18] font-semibold tracking-[-0.23px]">{title}</h1>
          <p className="mb-8 text-base leading-[1.6] text-body opacity-90">{sub}</p>
          {extra}
        </div>
      </aside>

      <main className="flex items-center justify-center bg-surface p-6">
        <div className="w-full max-w-[440px]">{children}</div>
      </main>
    </div>
  )
}
