#!/usr/bin/env python3
"""부하 테스트용 OpenAI Chat Completions 대역. 실제 OpenAI를 부르지 않고(비용) 정해진 지연 뒤 Structured Output 형식으로 답한다.

사용: python3 scripts/load-test/openai-stub.py [--port 18090] [--delay-ms 3000]
앱은 SPRING_AI_OPENAI_BASE_URL=http://localhost:18090 으로 이 서버를 본다 (scripts/load-test/run-app.sh).
응답 레시피는 사용자 메시지("가진 재료: a, b")의 재료만 써서 AiRecipeDraftValidator를 통과한다.
"""
import argparse
import json
import re
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def drafts(ingredients):
    return {"recipes": [{
        "title": f"{'·'.join(ingredients[:3])} 볶음 {n}",
        "difficulty": "EASY",
        "cookTimeMinutes": 15,
        "servings": 1,
        "ingredients": [{"name": name, "quantity": 100, "unit": "g"} for name in ingredients],
        "steps": ["재료를 손질한다.", "팬에 볶는다.", "그릇에 담는다."],
    } for n in (1, 2)]}


def user_ingredients(body):
    for m in body.get("messages", []):
        text = m.get("content") if isinstance(m.get("content"), str) else ""
        found = re.search(r"가진 재료:\s*(.+)", text)
        if m.get("role") == "user" and found:
            return [s.strip() for s in found.group(1).split(",") if s.strip()]
    return []


class Handler(BaseHTTPRequestHandler):
    delay = 3.0

    def read_body(self):
        if self.headers.get("Transfer-Encoding", "").lower() != "chunked":  # Spring RestClient는 chunked로 보낸다
            return self.rfile.read(int(self.headers.get("Content-Length", 0)))
        data = b""
        while (size := int(self.rfile.readline().strip().split(b";")[0], 16)) > 0:
            data += self.rfile.read(size)
            self.rfile.readline()
        self.rfile.readline()
        return data

    def do_POST(self):
        body = json.loads(self.read_body() or b"{}")
        time.sleep(self.delay)
        content = json.dumps(drafts(user_ingredients(body)), ensure_ascii=False)
        payload = json.dumps({
            "id": "chatcmpl-stub", "object": "chat.completion", "created": int(time.time()),
            "model": body.get("model", "stub"),
            "choices": [{"index": 0, "finish_reason": "stop",
                         "message": {"role": "assistant", "content": content}}],
            "usage": {"prompt_tokens": 0, "completion_tokens": 0, "total_tokens": 0},
        }, ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--port", type=int, default=18090)
    p.add_argument("--delay-ms", type=int, default=3000)
    a = p.parse_args()
    assert drafts(["대파", "달걀"])["recipes"][0]["ingredients"][1]["name"] == "달걀"
    assert user_ingredients({"messages": [{"role": "user", "content": "가진 재료: 대파, 달걀"}]}) == ["대파", "달걀"]
    Handler.delay = a.delay_ms / 1000
    print(f"OpenAI stub on :{a.port}, delay {a.delay_ms}ms", flush=True)
    ThreadingHTTPServer(("127.0.0.1", a.port), Handler).serve_forever()
