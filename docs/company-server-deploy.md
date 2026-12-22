# 회사 리눅스 서버 배포

개발 서버에서 확인한 ZIP을 그대로 운영에 올린다. 서버마다 다른 값은 ZIP 밖의 환경변수 파일에만 둔다. 기본 설치 경로는 `/app/partner/coupangai`이며, 다른 곳에 설치하면 `AI_ENV_FILE`로 환경변수 파일 위치를 지정한다.

## 1. 서버 확인

| 확인할 것 | 비고 |
|---|---|
| `api.openai.com:443` 접속 | 막혀 있으면 실제 추론을 할 수 없다. 가장 먼저 확인 |
| 프록시 주소·회사 인증서 | 필요하면 `AI_JAVA_OPTS`에 지정 |
| Java 17 | 기존 Java는 두고 별도 경로에 설치 |
| 설치 폴더·실행 계정·포트 | 실행 계정이 설치 폴더에 쓸 수 있어야 한다. 기본 포트 8081 |
| 호출 서버 → ai 서버 방화벽, HTTPS 처리 위치 | 앱 자체는 HTTP로 수신한다 |

서버에서 접속을 확인한다. 키는 필요 없고 **401이 나오면 접속 성공**이다.

```sh
curl -sS -o /dev/null -w '%{http_code}\n' https://api.openai.com/v1/models
```

> **운영 서버에서는 `curl`을 입력하지 않는다.** 접근통제(HIWARE)가 금지 명령으로 막고, 반복하면 세션이 차단된다. 운영의 접속 확인은 서버·방화벽 담당자에게 요청한다. 4절과 6절의 `curl` 명령도 운영에서는 담당자가 허용한 방법으로 실행한다.

2026-12-16 확인: 개발 서버는 401(접속 성공), 운영 서버는 명령이 차단되어 미확인.

`curl`이 성공해도 Java는 인증서 목록을 따로 쓰므로 4절의 실제 호출까지 확인해야 한다.

## 2. ZIP 만들기

JDK 17로 실행한다. 테스트를 통과해야 ZIP이 생성된다.

```sh
mvn -Pserver-dist clean package
```

`target/ai-agent-service-<시각>.zip`이 생긴다. 시각은 UTC라 한국 시각보다 9시간 이르다. 프로필 없는 기본 빌드와 Docker 빌드는 ZIP을 만들지 않는다.

## 3. 설치와 시작

```text
/app/partner/coupangai
├─ conf/ai-agent.env        환경변수 (직접 작성, 재배포해도 유지)
├─ logs/                    ai-agent.log, ai-usage.jsonl, start.out
├─ data/evaluation/         운영 표본
├─ ai-agent.pid
└─ ai-agent-service-<시각>/bin   ZIP을 푼 폴더 (버전마다 하나)
```

처음 한 번만 환경변수 파일을 만든다.

```sh
cd /app/partner/coupangai
unzip ai-agent-service-<시각>.zip
mkdir -p conf
cp ai-agent-service-<시각>/bin/ai-agent.env.example conf/ai-agent.env
chmod 600 conf/ai-agent.env
vi conf/ai-agent.env
```

| 변수 | 개발 | 운영 |
|---|---|---|
| `AI_JAVA_HOME` | Java 17 경로 | Java 17 경로 |
| `OPENAI_API_KEY`, `AI_AGENT_API_KEY` | 개발용 키 | 개발과 다른 키 |
| `AI_AGENT_API_KEY_ID` | `internal-dev` | `internal-prod` |
| `AI_AGENT_RATE_LIMIT_PER_MINUTE` | 30 | 예상 호출량에 맞춰 결정 |
| `OPENAI_MODEL` | Railway와 같은 값 | 같음 |
| `EVALUATION_ENABLED` | `false` | `true` |

시작·상태·종료:

```sh
ai-agent-service-<시각>/bin/ai-agent.sh start
ai-agent-service-<시각>/bin/ai-agent.sh status
ai-agent-service-<시각>/bin/ai-agent.sh stop
```

`stop`은 추론 중인 요청을 기다리므로 최대 100초 걸릴 수 있다. 서버 재부팅 시 자동 시작은 포함하지 않는다.

## 4. 확인

키가 명령 기록에 남지 않도록 환경변수 파일에서 읽는다. `request.json`은 저장소의 `examples/ai-request.json`을 복사해 쓴다.

```sh
. /app/partner/coupangai/conf/ai-agent.env
URL=http://127.0.0.1:$PORT/api/v1/coupang/purchase-options/infer

# ① 화면: 200
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:$PORT/api-reference.html
# ② 키 없음: 401
curl -s -o /dev/null -w '%{http_code}\n' -X POST "$URL?testMode=true" -H 'Content-Type: application/json' --data-binary @request.json
# ③ 모의 호출: resultStatus=TEST_MODE
curl -s -X POST "$URL?testMode=true" -H 'Content-Type: application/json' -H "X-API-Key: $AI_AGENT_API_KEY" --data-binary @request.json
# ④ 실제 호출 1건: AI 응답 확인 (OpenAI 요금 발생)
curl -s -X POST "$URL" -H 'Content-Type: application/json' -H "X-API-Key: $AI_AGENT_API_KEY" --data-binary @request.json
```

⑤ ④ 뒤에 `logs/ai-usage.jsonl`에 기록이 늘었는지, ⑥ 호출할 서버에서도 ②가 401로 응답하는지, ⑦ `stop` 후 다시 `start`되는지 확인한다.

| 증상 | 확인 |
|---|---|
| 시작 실패 | `logs/ai-agent.log`, `logs/start.out`. `Service API key ... must be configured`면 `AI_AGENT_API_KEY`가 비었거나 ID와 같다 |
| `AI_NOT_CONFIGURED` | `OPENAI_API_KEY` 누락 |
| `AI_UPSTREAM_ERROR`, `AI_TIMEOUT` | `logs/ai-agent.log`의 `ai_call_failed` 줄. 아래 표 참고 |
| `INTERNAL_ERROR` | 서버 코드 오류. `logs/ai-agent.log`의 예외 스택 |
| `AI_RATE_LIMIT` | OpenAI 계정의 크레딧·한도 |
| `RATE_LIMIT_EXCEEDED` | `AI_AGENT_RATE_LIMIT_PER_MINUTE` |

`ai_call_failed`의 `upstream_status`는 OpenAI가 돌려준 HTTP 상태, `cause`는 예외 종류다.

| 값 | 원인 |
|---|---|
| `upstream_status=401` | OpenAI 키 오류·만료 |
| `upstream_status=400`, `404` | 요청 형식 또는 모델 설정 |
| `upstream_status=403` | OpenAI 권한 또는 프록시 차단 |
| `upstream_status=5xx` | OpenAI 또는 중간 프록시 장애 |
| `cause`에 `UnknownHostException` | DNS·프록시 |
| `cause`에 `ConnectException` | 방화벽 거부 |
| `cause`에 `SSLHandshakeException` | 회사 인증서 |
| `cause`에 `SocketTimeoutException` | `elapsed_ms`가 연결 제한(기본 5초) 근처면 방화벽 차단, 읽기 제한(기본 30초) 근처면 응답 지연 |

### 요청·응답 원문 보기

판정이 예상과 다르면 호출자가 보낸 값과 응답 전체를 기록해 확인한다. `conf/ai-agent.env`에 아래를 넣고 재시작한다.

```sh
AI_TRACE_LOG_ENABLED=true
```

```sh
cd /app/partner/coupangai/logs
# 호출마다 판정 요약 한 줄
tail -F ai-agent.log | grep --line-buffered inference_result
# 특정 상품의 마지막 요청·응답 전체
grep '"goodsId":"상품코드"' ai-trace.jsonl | tail -1
```

상품 본문과 담당자 연락처가 그대로 남으므로 확인이 끝나면 `false`로 되돌린다. 자세한 내용은 [AI 운영 문서](../src/main/resources/static/ai-operations.md)의 "요청·응답 원문 로그" 참고.

## 5. 재배포와 되돌리기

처음 설치한 폴더 이름을 `ai-agent-service`로 바꿔 두면 이후에는 `bin/deploy.sh`로 배포한다.

1. `mvn -Pserver-dist clean install`로 만든 ZIP을 `/app/partner/coupangai`에 올린다.
2. 배포한다. 가장 최근 ZIP을 골라 확인 → 종료 → 폴더 교체 → 시작까지 처리한다.

```sh
/app/partner/coupangai/ai-agent-service/bin/deploy.sh            # 배포
/app/partner/coupangai/ai-agent-service/bin/deploy.sh rollback   # 바로 전 버전으로 되돌리기
```

- 종료부터 시작 완료까지는 요청을 받지 못한다.
- ZIP이 손상됐으면 실행 중인 버전을 멈추지 않는다. 새 버전이 시작되지 않으면 이전 버전으로 되돌리고, 실패한 버전은 `ai-agent-service-failed`에 남긴다.
- 이전 버전은 `ai-agent-service-prev`에 하나만 보관한다. 올린 ZIP은 지우지 않으므로 필요하면 직접 정리한다.
- `deploy.sh`가 없는 버전이 설치돼 있으면 처음 한 번은 ZIP에서 꺼내 실행한다: `unzip -jo <ZIP> '*/bin/deploy.sh' && sh deploy.sh`

## 6. 운영 전환

- 4절 확인이 끝난 뒤 호출하는 쪽의 주소와 키를 연결한다. 읽기 타임아웃은 90초 이상으로 둔다.
- [API 명세](../src/main/resources/static/api-reference.md)의 운영 주소를 회사 주소로 바꾼다.
- Railway는 평가용으로 유지한다. 저장소의 평가 스크립트는 계속 Railway를 사용한다.
- 운영 표본은 회사 서버의 `data/evaluation`에 쌓인다. 데이터셋이 월별(1,000건 초과 시 추가)로 나뉘므로, 검토할 달의 백업 ZIP을 평가 API로 받아 Railway 평가 화면에서 가져온다.

```sh
EVAL=http://127.0.0.1:$PORT/api/v1/evaluation/datasets
curl -s -H "X-API-Key: $AI_AGENT_API_KEY" "$EVAL"
curl -s -H "X-API-Key: $AI_AGENT_API_KEY" -o production-sample.zip "$EVAL/<데이터셋 ID>/backup"
```
