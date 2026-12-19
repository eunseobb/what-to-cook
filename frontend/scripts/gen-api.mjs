// npm run gen:api: 백엔드 OpenAPI 스펙으로 src/api/schema.d.ts를 만든다. 주소는 API_DOCS_URL로 바꾼다.
// 셸 문법(${VAR:-기본값})을 쓰지 않아 Windows cmd에서도 같은 명령으로 돈다.
import { writeFileSync } from 'node:fs'
import openapiTS, { astToString, COMMENT_HEADER } from 'openapi-typescript'

const url = process.env.API_DOCS_URL || 'http://localhost:8080/v3/api-docs'
// 응답 DTO(record)에는 required가 없어 그대로 두면 모든 필드가 optional이 된다. required가 없는 스키마만 전 필드를 필수로 본다.
const ast = await openapiTS(new URL(url), { propertiesRequiredByDefault: true })
writeFileSync(new URL('../src/api/schema.d.ts', import.meta.url), COMMENT_HEADER + astToString(ast))
console.log(`src/api/schema.d.ts <- ${url}`)
