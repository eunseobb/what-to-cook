import { describe, expect, it } from 'vitest'
import { aiHref, parseIds, searchHref } from './searchHref'

describe('parseIds', () => {
  it('양의 정수 ID만 순서를 지켜 중복 없이 남긴다', () => {
    expect(parseIds(['5', '1', '5', '0', '-3', '1.5', 'abc', '', '9007199254740993', '2'])).toEqual([5, 1, 2])
  })
})

describe('searchHref·aiHref', () => {
  it('재료와 태그를 반복 쿼리 파라미터로 만든다', () => {
    expect(searchHref([1, 5], [3])).toBe('/search?ingredient=1&ingredient=5&tag=3')
    expect(aiHref([1], [])).toBe('/recommendations/ai?ingredient=1')
  })

  it('만든 주소를 다시 파싱하면 같은 조건이 된다(새로고침·공유)', () => {
    const query = new URLSearchParams(searchHref([7, 2], [4, 9]).split('?')[1])
    expect(parseIds(query.getAll('ingredient'))).toEqual([7, 2])
    expect(parseIds(query.getAll('tag'))).toEqual([4, 9])
  })
})
