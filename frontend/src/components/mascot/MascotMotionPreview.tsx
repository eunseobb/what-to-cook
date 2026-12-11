import { useEffect, useState } from 'react'
import './mascot-motion-preview.css'

interface Motion {
  id: 'land' | 'waddle' | 'roll'
  name: string
  image: string
}

export default function MascotMotionPreview() {
  const [motions, setMotions] = useState<Motion[]>([])
  const [failed, setFailed] = useState(false)
  const [playing, setPlaying] = useState(() => !window.matchMedia('(prefers-reduced-motion: reduce)').matches)

  useEffect(() => {
    const controller = new AbortController()
    fetch('/api/dev/mascot-motions', { signal: controller.signal })
      .then((response) => {
        if (!response.ok) throw new Error('미리보기 API 오류')
        return response.json() as Promise<Motion[]>
      })
      .then(setMotions)
      .catch(() => {
        if (!controller.signal.aborted) setFailed(true)
      })
    return () => controller.abort()
  }, [])

  return (
    <main className="mascot-preview">
      <header className="mascot-preview__header">
        <h1>캐릭터 모션 테스트</h1>
        {motions.length > 0 && (
          <button type="button" onClick={() => setPlaying(!playing)}>
            {playing ? '일시정지' : '재생'}
          </button>
        )}
      </header>
      {failed && <p role="alert">모션 데이터를 불러오지 못했어요.</p>}
      {!failed && motions.length === 0 && <p role="status">모션을 불러오는 중…</p>}
      <ul className="mascot-preview__grid" data-playing={playing}>
        {motions.map(({ id, name, image }) => (
          <li className="mascot-preview__card" key={id}>
            <h2>{name}</h2>
            <div className={`mascot-preview__stage mascot-preview__stage--${id}`} aria-hidden="true">
              <div className="mascot-preview__track">
                <img src={`${import.meta.env.BASE_URL}mascots/${image}`} alt="" width={112} height={112} />
              </div>
            </div>
          </li>
        ))}
      </ul>
    </main>
  )
}
